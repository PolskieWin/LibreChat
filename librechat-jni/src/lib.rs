use std::sync::{Arc, Once, OnceLock};

use jni::objects::{GlobalRef, JByteBuffer, JClass, JObject, JShortArray, JString, JValue};
use jni::sys::{jfloat, jint, jshort, jstring};
use jni::{JNIEnv, JavaVM};
use parking_lot::Mutex;
use serde::Serialize;

use librechat_core::engine::{ChannelCreateSpec, LibreChatEngine};
use librechat_core::error::{LibreChatError, Result};

static ENGINE: Mutex<Option<Arc<LibreChatEngine>>> = Mutex::new(None);
static JVM_CELL: OnceLock<JavaVM> = OnceLock::new();
static LISTENER_REF: Mutex<Option<GlobalRef>> = Mutex::new(None);
#[cfg(target_os = "android")]
static NDK_CTX_INIT_ONCE: Once = Once::new();
#[cfg(target_os = "android")]
static ANDROID_CTX_REF: OnceLock<GlobalRef> = OnceLock::new();

#[derive(Serialize)]
struct JniResponse<T: Serialize> {
    ok: bool,
    #[serde(skip_serializing_if = "Option::is_none")]
    data: Option<T>,
    #[serde(skip_serializing_if = "Option::is_none")]
    error: Option<String>,
}

fn ok_json<T: Serialize>(data: T) -> String {
    serde_json::to_string(&JniResponse {
        ok: true,
        data: Some(data),
        error: None,
    })
    .unwrap_or_else(|e| err_json(&format!("json serialize failed: {e}")))
}

fn err_json(msg: &str) -> String {
    serde_json::to_string(&JniResponse::<()> {
        ok: false,
        data: None,
        error: Some(msg.to_string()),
    })
    .unwrap_or_else(|_| "{\"ok\":false,\"error\":\"internal error\"}".to_string())
}

fn result_to_jstring(env: &mut JNIEnv, res: Result<impl Serialize>) -> jstring {
    let text = match res {
        Ok(val) => ok_json(val),
        Err(err) => {
            let msg = err.to_string();
            librechat_core::diag_log::error("jni", &msg);
            err_json(&msg)
        }
    };
    env.new_string(text)
        .map(|s| s.into_raw())
        .unwrap_or(std::ptr::null_mut())
}

fn jni_guard<T: Serialize, F: FnOnce(&mut JNIEnv) -> Result<T>>(
    env: &mut JNIEnv,
    f: F,
) -> jstring {
    let res = match std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| f(env))) {
        Ok(inner) => inner,
        Err(payload) => {
            let msg = if let Some(s) = payload.downcast_ref::<&str>() {
                (*s).to_string()
            } else if let Some(s) = payload.downcast_ref::<String>() {
                s.clone()
            } else {
                "unknown native panic".to_string()
            };
            librechat_core::diag_log::error("jni-panic", &msg);
            Err(LibreChatError::Network(format!("native panic recovered: {msg}")))
        }
    };
    result_to_jstring(env, res)
}

fn str_arg(env: &mut JNIEnv, s: &JString) -> Result<String> {
    if s.is_null() {
        return Ok(String::new());
    }
    env.get_string(s)
        .map(|js| js.into())
        .map_err(|e| LibreChatError::InvalidInput(format!("jni string: {e}")))
}

fn get_engine() -> Result<Arc<LibreChatEngine>> {
    ENGINE
        .lock()
        .clone()
        .ok_or_else(|| LibreChatError::Network("core not initialized".into()))
}

#[cfg(target_os = "android")]
fn ensure_android_context(env: &JNIEnv, context: &JObject) {
    if context.is_null() {
        return;
    }
    NDK_CTX_INIT_ONCE.call_once(|| {
        if let (Ok(vm), Ok(gref)) = (env.get_java_vm(), env.new_global_ref(context)) {
            let vm_ptr = vm.get_java_vm_pointer() as *mut std::ffi::c_void;
            let ctx_ptr = gref.as_obj().as_raw() as *mut std::ffi::c_void;
            if ANDROID_CTX_REF.set(gref).is_ok() {
                // Keep JavaVM and GlobalRef<Application> initialized once for iroh/netdev/n0-dns-resolver.
                unsafe { ndk_context::initialize_android_context(vm_ptr, ctx_ptr) };
            }
        }
    });
}

#[cfg(not(target_os = "android"))]
fn ensure_android_context(_env: &JNIEnv, _context: &JObject) {}

#[no_mangle]
pub extern "system" fn Java_com_polskiewin_librechat_nativebridge_LibreChatNative_initCore(
    mut env: JNIEnv,
    _cls: JClass,
    context: JObject,
    data_dir: JString,
    listener: JObject,
) -> jstring {
    jni_guard(&mut env, |env| {
        ensure_android_context(env, &context);
        let dir = str_arg(env, &data_dir)?;

        if let (Ok(vm), Ok(gref)) = (env.get_java_vm(), env.new_global_ref(&listener)) {
            let _ = JVM_CELL.set(vm);
            *LISTENER_REF.lock() = Some(gref);
        }

        let callback = Arc::new(|event_json: String| {
            let Some(vm) = JVM_CELL.get() else {
                return;
            };
            let Some(gref) = LISTENER_REF.lock().clone() else {
                return;
            };
            if let Ok(mut env) = vm.attach_current_thread() {
                if let Ok(jstr) = env.new_string(&event_json) {
                    let obj = gref.as_obj();
                    let _ = env.call_method(
                        obj,
                        "onCoreEvent",
                        "(Ljava/lang/String;)V",
                        &[JValue::Object(&jstr)],
                    );
                }
                if env.exception_check().unwrap_or(false) {
                    let _ = env.exception_clear();
                }
            }
        });

        if ENGINE.lock().is_some() {
            return Ok(true);
        }

        let eng = LibreChatEngine::initialize(dir, callback)?;
        let screen_cb: librechat_core::network::ScreenFrameCallback = Arc::new(
            |codec: &str, width: u32, height: u32, is_keyframe: bool, pts_us: i64, nal_bytes: &[u8]| {
                let Some(vm) = JVM_CELL.get() else {
                    return;
                };
                let Some(gref) = LISTENER_REF.lock().clone() else {
                    return;
                };
                if let Ok(mut env) = vm.attach_current_thread() {
                    if let (Ok(jcodec), Ok(jbytes)) = (
                        env.new_string(codec),
                        env.byte_array_from_slice(nal_bytes),
                    ) {
                        let obj = gref.as_obj();
                        let jarr_obj = JObject::from(jbytes);
                        let _ = env.call_method(
                            obj,
                            "onScreenShareFrame",
                            "(Ljava/lang/String;IIZJ[B)V",
                            &[
                                JValue::Object(&jcodec),
                                JValue::Int(width as jni::sys::jint),
                                JValue::Int(height as jni::sys::jint),
                                JValue::Bool(if is_keyframe { 1 } else { 0 }),
                                JValue::Long(pts_us as jni::sys::jlong),
                                JValue::Object(&jarr_obj),
                            ],
                        );
                    }
                    if env.exception_check().unwrap_or(false) {
                        let _ = env.exception_clear();
                    }
                }
            },
        );
        eng.set_screen_frame_callback(screen_cb);
        *ENGINE.lock() = Some(Arc::new(eng));
        Ok(true)
    })
}

#[no_mangle]
pub extern "system" fn Java_com_polskiewin_librechat_nativebridge_LibreChatNative_getBootState(
    mut env: JNIEnv,
    _cls: JClass,
) -> jstring {
    jni_guard(&mut env, |_| get_engine()?.get_boot_state())
}

#[no_mangle]
pub extern "system" fn Java_com_polskiewin_librechat_nativebridge_LibreChatNative_signUp(
    mut env: JNIEnv,
    _cls: JClass,
    username: JString,
    display_name: JString,
    passphrase: JString,
    pronouns: JString,
    bio: JString,
) -> jstring {
    jni_guard(&mut env, |env| {
        let eng = get_engine()?;
        let u = str_arg(env, &username)?;
        let d = str_arg(env, &display_name)?;
        let p = str_arg(env, &passphrase)?;
        let pr = str_arg(env, &pronouns)?;
        let b = str_arg(env, &bio)?;
        eng.sign_up(&u, &d, &p, &pr, &b)
    })
}

#[no_mangle]
pub extern "system" fn Java_com_polskiewin_librechat_nativebridge_LibreChatNative_loginUnlock(
    mut env: JNIEnv,
    _cls: JClass,
    passphrase: JString,
) -> jstring {
    jni_guard(&mut env, |env| {
        let eng = get_engine()?;
        let p = str_arg(env, &passphrase)?;
        eng.login_unlock(&p)
    })
}

#[no_mangle]
pub extern "system" fn Java_com_polskiewin_librechat_nativebridge_LibreChatNative_importRecoveryPhrase(
    mut env: JNIEnv,
    _cls: JClass,
    phrase: JString,
    username: JString,
    display_name: JString,
    new_passphrase: JString,
) -> jstring {
    jni_guard(&mut env, |env| {
        let eng = get_engine()?;
        let ph = str_arg(env, &phrase)?;
        let u = str_arg(env, &username)?;
        let d = str_arg(env, &display_name)?;
        let np = str_arg(env, &new_passphrase)?;
        eng.import_recovery_phrase(&ph, &u, &d, &np)
    })
}

#[no_mangle]
pub extern "system" fn Java_com_polskiewin_librechat_nativebridge_LibreChatNative_importArmoredBackup(
    mut env: JNIEnv,
    _cls: JClass,
    armored_backup: JString,
    backup_passphrase: JString,
    local_passphrase: JString,
    username: JString,
    display_name: JString,
) -> jstring {
    jni_guard(&mut env, |env| {
        let eng = get_engine()?;
        let ab = str_arg(env, &armored_backup)?;
        let bp = str_arg(env, &backup_passphrase)?;
        let lp = str_arg(env, &local_passphrase)?;
        let u = str_arg(env, &username)?;
        let d = str_arg(env, &display_name)?;
        eng.import_armored_backup(&ab, &bp, &lp, &u, &d)
    })
}

#[no_mangle]
pub extern "system" fn Java_com_polskiewin_librechat_nativebridge_LibreChatNative_exportBackup(
    mut env: JNIEnv,
    _cls: JClass,
    passphrase: JString,
) -> jstring {
    jni_guard(&mut env, |env| {
        let eng = get_engine()?;
        let p = str_arg(env, &passphrase)?;
        eng.export_backup(&p)
    })
}

#[no_mangle]
pub extern "system" fn Java_com_polskiewin_librechat_nativebridge_LibreChatNative_updateProfile(
    mut env: JNIEnv,
    _cls: JClass,
    display_name: JString,
    pronouns: JString,
    bio: JString,
    accent_color: JString,
    badges_json: JString,
    show_hours_badge: jni::sys::jboolean,
    game_playtime_tag: JString,
    active_server_id: JString,
    avatar_path: JString,
    banner_path: JString,
) -> jstring {
    jni_guard(&mut env, |env| {
        let eng = get_engine()?;
        let d = str_arg(env, &display_name)?;
        let pr = str_arg(env, &pronouns)?;
        let b = str_arg(env, &bio)?;
        let ac = str_arg(env, &accent_color)?;
        let bj = str_arg(env, &badges_json)?;
        let badges: Vec<String> = serde_json::from_str(&bj).unwrap_or_default();
        let gp = str_arg(env, &game_playtime_tag)?;
        let sid = str_arg(env, &active_server_id)?;
        let av = str_arg(env, &avatar_path)?;
        let bn = str_arg(env, &banner_path)?;
        eng.update_profile(
            &d,
            &pr,
            &b,
            &ac,
            badges,
            show_hours_badge != 0,
            &gp,
            &sid,
            &av,
            &bn,
        )
    })
}

#[no_mangle]
pub extern "system" fn Java_com_polskiewin_librechat_nativebridge_LibreChatNative_getMyEndpointTicket(
    mut env: JNIEnv,
    _cls: JClass,
) -> jstring {
    jni_guard(&mut env, |_| get_engine()?.get_my_endpoint_ticket())
}

#[no_mangle]
pub extern "system" fn Java_com_polskiewin_librechat_nativebridge_LibreChatNative_connectPeerTicket(
    mut env: JNIEnv,
    _cls: JClass,
    ticket: JString,
) -> jstring {
    jni_guard(&mut env, |env| {
        let eng = get_engine()?;
        let t = str_arg(env, &ticket)?;
        eng.connect_peer_ticket(&t)
    })
}

#[no_mangle]
pub extern "system" fn Java_com_polskiewin_librechat_nativebridge_LibreChatNative_listPeers(
    mut env: JNIEnv,
    _cls: JClass,
) -> jstring {
    jni_guard(&mut env, |_| get_engine()?.list_peers())
}

#[no_mangle]
pub extern "system" fn Java_com_polskiewin_librechat_nativebridge_LibreChatNative_listConversations(
    mut env: JNIEnv,
    _cls: JClass,
) -> jstring {
    jni_guard(&mut env, |_| get_engine()?.list_conversations())
}

#[no_mangle]
pub extern "system" fn Java_com_polskiewin_librechat_nativebridge_LibreChatNative_openOrCreateDm(
    mut env: JNIEnv,
    _cls: JClass,
    peer_node_id: JString,
) -> jstring {
    jni_guard(&mut env, |env| {
        let eng = get_engine()?;
        let id = str_arg(env, &peer_node_id)?;
        eng.open_or_create_dm(&id)
    })
}

#[no_mangle]
pub extern "system" fn Java_com_polskiewin_librechat_nativebridge_LibreChatNative_createGroup(
    mut env: JNIEnv,
    _cls: JClass,
    title: JString,
    topic: JString,
    member_node_ids_json: JString,
) -> jstring {
    jni_guard(&mut env, |env| {
        let eng = get_engine()?;
        let t = str_arg(env, &title)?;
        let tp = str_arg(env, &topic)?;
        let members_raw = str_arg(env, &member_node_ids_json)?;
        let members: Vec<String> = serde_json::from_str(&members_raw).unwrap_or_default();
        eng.create_group(&t, &tp, members)
    })
}

#[no_mangle]
pub extern "system" fn Java_com_polskiewin_librechat_nativebridge_LibreChatNative_joinGroupByInvite(
    mut env: JNIEnv,
    _cls: JClass,
    invite_code: JString,
) -> jstring {
    jni_guard(&mut env, |env| {
        let eng = get_engine()?;
        let code = str_arg(env, &invite_code)?;
        eng.join_group_by_invite(&code)
    })
}

#[no_mangle]
pub extern "system" fn Java_com_polskiewin_librechat_nativebridge_LibreChatNative_listMessages(
    mut env: JNIEnv,
    _cls: JClass,
    conversation_id: JString,
    limit: jni::sys::jint,
) -> jstring {
    jni_guard(&mut env, |env| {
        let eng = get_engine()?;
        let cid = str_arg(env, &conversation_id)?;
        eng.list_messages(&cid, limit.max(1) as usize)
    })
}

#[no_mangle]
pub extern "system" fn Java_com_polskiewin_librechat_nativebridge_LibreChatNative_sendMessage(
    mut env: JNIEnv,
    _cls: JClass,
    conversation_id: JString,
    body: JString,
    reply_to_id: JString,
) -> jstring {
    jni_guard(&mut env, |env| {
        let eng = get_engine()?;
        let cid = str_arg(env, &conversation_id)?;
        let b = str_arg(env, &body)?;
        let reply = str_arg(env, &reply_to_id)?;
        let reply_opt = if reply.is_empty() { None } else { Some(reply) };
        eng.send_message(&cid, &b, reply_opt.as_deref())
    })
}

#[no_mangle]
pub extern "system" fn Java_com_polskiewin_librechat_nativebridge_LibreChatNative_sendTyping(
    mut env: JNIEnv,
    _cls: JClass,
    conversation_id: JString,
    is_typing: jni::sys::jboolean,
) -> jstring {
    jni_guard(&mut env, |env| {
        let eng = get_engine()?;
        let cid = str_arg(env, &conversation_id)?;
        eng.send_typing(&cid, is_typing != 0)?;
        Ok(true)
    })
}

#[no_mangle]
pub extern "system" fn Java_com_polskiewin_librechat_nativebridge_LibreChatNative_markConversationRead(
    mut env: JNIEnv,
    _cls: JClass,
    conversation_id: JString,
) -> jstring {
    jni_guard(&mut env, |env| {
        let eng = get_engine()?;
        let cid = str_arg(env, &conversation_id)?;
        eng.mark_conversation_read(&cid)?;
        Ok(true)
    })
}

#[no_mangle]
pub extern "system" fn Java_com_polskiewin_librechat_nativebridge_LibreChatNative_toggleReaction(
    mut env: JNIEnv,
    _cls: JClass,
    conversation_id: JString,
    message_id: JString,
    emoji: JString,
) -> jstring {
    jni_guard(&mut env, |env| {
        let eng = get_engine()?;
        let cid = str_arg(env, &conversation_id)?;
        let mid = str_arg(env, &message_id)?;
        let em = str_arg(env, &emoji)?;
        eng.toggle_reaction(&cid, &mid, &em)?;
        Ok(true)
    })
}

#[no_mangle]
pub extern "system" fn Java_com_polskiewin_librechat_nativebridge_LibreChatNative_sendFile(
    mut env: JNIEnv,
    _cls: JClass,
    conversation_id: JString,
    source_path: JString,
    file_name: JString,
    mime_type: JString,
    caption: JString,
) -> jstring {
    jni_guard(&mut env, |env| {
        let eng = get_engine()?;
        let cid = str_arg(env, &conversation_id)?;
        let sp = str_arg(env, &source_path)?;
        let fnm = str_arg(env, &file_name)?;
        let mm = str_arg(env, &mime_type)?;
        let cap = str_arg(env, &caption)?;
        eng.send_file(&cid, &sp, &fnm, &mm, &cap)
    })
}

#[no_mangle]
pub extern "system" fn Java_com_polskiewin_librechat_nativebridge_LibreChatNative_resumeIncompleteTransfers(
    mut env: JNIEnv,
    _cls: JClass,
) -> jstring {
    jni_guard(&mut env, |_| {
        let eng = get_engine()?;
        eng.resume_incomplete_transfers()?;
        Ok(true)
    })
}

#[no_mangle]
pub extern "system" fn Java_com_polskiewin_librechat_nativebridge_LibreChatNative_startVoiceCall(
    mut env: JNIEnv,
    _cls: JClass,
    conversation_id: JString,
) -> jstring {
    jni_guard(&mut env, |env| {
        let eng = get_engine()?;
        let cid = str_arg(env, &conversation_id)?;
        eng.start_voice_call(&cid)
    })
}

#[no_mangle]
pub extern "system" fn Java_com_polskiewin_librechat_nativebridge_LibreChatNative_endVoiceCall(
    mut env: JNIEnv,
    _cls: JClass,
) -> jstring {
    jni_guard(&mut env, |_| get_engine()?.end_voice_call())
}

#[no_mangle]
pub extern "system" fn Java_com_polskiewin_librechat_nativebridge_LibreChatNative_setCallMuteDeafen(
    mut env: JNIEnv,
    _cls: JClass,
    muted: jni::sys::jboolean,
    deafened: jni::sys::jboolean,
) -> jstring {
    jni_guard(&mut env, |_| {
        get_engine()?.set_call_mute_deafen(muted != 0, deafened != 0)
    })
}

#[no_mangle]
pub extern "system" fn Java_com_polskiewin_librechat_nativebridge_LibreChatNative_setScreenSharingState(
    mut env: JNIEnv,
    _cls: JClass,
    active: jni::sys::jboolean,
) -> jstring {
    jni_guard(&mut env, |_| {
        get_engine()?.set_screen_sharing_state(active != 0)
    })
}

#[no_mangle]
pub extern "system" fn Java_com_polskiewin_librechat_nativebridge_LibreChatNative_sendScreenShareFrame(
    mut env: JNIEnv,
    _cls: JClass,
    conversation_id: JString,
    codec: JString,
    width: jni::sys::jint,
    height: jni::sys::jint,
    is_keyframe: jni::sys::jboolean,
    timestamp_us: jni::sys::jlong,
    nal_buffer: JByteBuffer,
    length: jni::sys::jint,
) -> jstring {
    jni_guard(&mut env, |env| {
        let eng = get_engine()?;
        let cid = str_arg(env, &conversation_id)?;
        let cd = str_arg(env, &codec)?;
        let ptr = env
            .get_direct_buffer_address(&nal_buffer)
            .map_err(|e| LibreChatError::Media(format!("direct buffer: {e}")))?;
        let cap = env
            .get_direct_buffer_capacity(&nal_buffer)
            .map_err(|e| LibreChatError::Media(format!("buffer cap: {e}")))?;
        let len = (length.max(0) as usize).min(cap);
        let bytes = unsafe { std::slice::from_raw_parts(ptr, len) }.to_vec();
        eng.send_screen_share_frame(
            &cid,
            &cd,
            width.max(1) as u32,
            height.max(1) as u32,
            is_keyframe != 0,
            timestamp_us,
            bytes,
        )?;
        Ok(true)
    })
}

#[no_mangle]
pub extern "system" fn Java_com_polskiewin_librechat_nativebridge_LibreChatNative_getCallState(
    mut env: JNIEnv,
    _cls: JClass,
) -> jstring {
    jni_guard(&mut env, |_| Ok(get_engine()?.get_call_state()))
}

#[no_mangle]
pub extern "system" fn Java_com_polskiewin_librechat_nativebridge_LibreChatNative_declineIncomingCall(
    mut env: JNIEnv,
    _cls: JClass,
) -> jstring {
    jni_guard(&mut env, |_| Ok(get_engine()?.decline_incoming_call()))
}

#[no_mangle]
pub extern "system" fn Java_com_polskiewin_librechat_nativebridge_LibreChatNative_pushVoicePcmFrame(
    env: JNIEnv,
    _cls: JClass,
    pcm_array: JShortArray,
    length: jint,
) -> jfloat {
    std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| {
        let Ok(eng) = get_engine() else {
            return 0f32;
        };
        let n = (length.max(0) as usize).min(2048);
        if n == 0 || pcm_array.is_null() {
            return 0f32;
        }
        let mut buf = [0i16; 2048];
        if env
            .get_short_array_region(&pcm_array, 0, &mut buf[..n])
            .is_err()
        {
            return 0f32;
        }
        eng.push_voice_pcm_frame(&buf[..n])
    }))
    .unwrap_or(0f32)
}

#[no_mangle]
pub extern "system" fn Java_com_polskiewin_librechat_nativebridge_LibreChatNative_popVoicePcmFrame(
    env: JNIEnv,
    _cls: JClass,
    out_array: JShortArray,
    length: jint,
) -> jint {
    std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| {
        let n = (length.max(0) as usize).min(2048);
        if n == 0 || out_array.is_null() {
            return 0;
        }
        let mut buf = [0i16; 2048];
        let read = match get_engine() {
            Ok(eng) => eng.pop_voice_pcm_frame(&mut buf[..n]),
            Err(_) => 0,
        };
        let _ = env.set_short_array_region(&out_array, 0, &buf[..n] as &[jshort]);
        read as jint
    }))
    .unwrap_or(0)
}

#[no_mangle]
pub extern "system" fn Java_com_polskiewin_librechat_nativebridge_LibreChatNative_setPresenceStatus(
    mut env: JNIEnv,
    _cls: JClass,
    status: JString,
    custom_status: JString,
    active_game: JString,
) -> jstring {
    jni_guard(&mut env, |env| {
        let eng = get_engine()?;
        let st = str_arg(env, &status)?;
        let cs = str_arg(env, &custom_status)?;
        let ag = str_arg(env, &active_game)?;
        eng.set_presence_status(&st, &cs, &ag)
    })
}

#[no_mangle]
pub extern "system" fn Java_com_polskiewin_librechat_nativebridge_LibreChatNative_deleteOwnMessage(
    mut env: JNIEnv,
    _cls: JClass,
    conversation_id: JString,
    message_id: JString,
    delete_attachment: jni::sys::jboolean,
) -> jstring {
    jni_guard(&mut env, |env| {
        let eng = get_engine()?;
        let cid = str_arg(env, &conversation_id)?;
        let mid = str_arg(env, &message_id)?;
        eng.delete_own_message(&cid, &mid, delete_attachment != 0)
    })
}

#[no_mangle]
pub extern "system" fn Java_com_polskiewin_librechat_nativebridge_LibreChatNative_blockPeer(
    mut env: JNIEnv,
    _cls: JClass,
    peer_node_id: JString,
    reason: JString,
) -> jstring {
    jni_guard(&mut env, |env| {
        let eng = get_engine()?;
        let pid = str_arg(env, &peer_node_id)?;
        let rsn = str_arg(env, &reason)?;
        eng.block_peer(&pid, &rsn)
    })
}

#[no_mangle]
pub extern "system" fn Java_com_polskiewin_librechat_nativebridge_LibreChatNative_unblockPeer(
    mut env: JNIEnv,
    _cls: JClass,
    peer_node_id: JString,
) -> jstring {
    jni_guard(&mut env, |env| {
        let eng = get_engine()?;
        let pid = str_arg(env, &peer_node_id)?;
        eng.unblock_peer(&pid)
    })
}

#[no_mangle]
pub extern "system" fn Java_com_polskiewin_librechat_nativebridge_LibreChatNative_listBlockedPeers(
    mut env: JNIEnv,
    _cls: JClass,
) -> jstring {
    jni_guard(&mut env, |_| get_engine()?.list_blocked_peers())
}

#[no_mangle]
pub extern "system" fn Java_com_polskiewin_librechat_nativebridge_LibreChatNative_sendFriendRequest(
    mut env: JNIEnv,
    _cls: JClass,
    peer_node_id: JString,
) -> jstring {
    jni_guard(&mut env, |env| {
        let eng = get_engine()?;
        let pid = str_arg(env, &peer_node_id)?;
        eng.send_friend_request(&pid)
    })
}

#[no_mangle]
pub extern "system" fn Java_com_polskiewin_librechat_nativebridge_LibreChatNative_respondFriendRequest(
    mut env: JNIEnv,
    _cls: JClass,
    peer_node_id: JString,
    accept: jni::sys::jboolean,
) -> jstring {
    jni_guard(&mut env, |env| {
        let eng = get_engine()?;
        let pid = str_arg(env, &peer_node_id)?;
        eng.respond_friend_request(&pid, accept != 0)
    })
}

#[no_mangle]
pub extern "system" fn Java_com_polskiewin_librechat_nativebridge_LibreChatNative_removeFriend(
    mut env: JNIEnv,
    _cls: JClass,
    peer_node_id: JString,
) -> jstring {
    jni_guard(&mut env, |env| {
        let eng = get_engine()?;
        let pid = str_arg(env, &peer_node_id)?;
        eng.remove_friend(&pid)
    })
}

#[no_mangle]
pub extern "system" fn Java_com_polskiewin_librechat_nativebridge_LibreChatNative_getHideIp(
    mut env: JNIEnv,
    _cls: JClass,
) -> jstring {
    jni_guard(&mut env, |_| get_engine()?.get_hide_ip())
}

#[no_mangle]
pub extern "system" fn Java_com_polskiewin_librechat_nativebridge_LibreChatNative_setHideIp(
    mut env: JNIEnv,
    _cls: JClass,
    enabled: jni::sys::jboolean,
) -> jstring {
    jni_guard(&mut env, |_| get_engine()?.set_hide_ip(enabled != 0))
}

#[no_mangle]
pub extern "system" fn Java_com_polskiewin_librechat_nativebridge_LibreChatNative_forwardMessage(
    mut env: JNIEnv,
    _cls: JClass,
    source_message_id: JString,
    target_conversation_id: JString,
) -> jstring {
    jni_guard(&mut env, |env| {
        let eng = get_engine()?;
        let src = str_arg(env, &source_message_id)?;
        let dst = str_arg(env, &target_conversation_id)?;
        eng.forward_message(&src, &dst)
    })
}

#[no_mangle]
pub extern "system" fn Java_com_polskiewin_librechat_nativebridge_LibreChatNative_recordActivityPulse(
    mut env: JNIEnv,
    _cls: JClass,
    delta_seconds: jni::sys::jlong,
) -> jstring {
    jni_guard(&mut env, |_| {
        get_engine()?.record_activity_pulse(delta_seconds.max(0) as u64)
    })
}

#[no_mangle]
pub extern "system" fn Java_com_polskiewin_librechat_nativebridge_LibreChatNative_getWrappedStats(
    mut env: JNIEnv,
    _cls: JClass,
) -> jstring {
    jni_guard(&mut env, |_| get_engine()?.get_wrapped_stats())
}

#[no_mangle]
pub extern "system" fn Java_com_polskiewin_librechat_nativebridge_LibreChatNative_createServer(
    mut env: JNIEnv,
    _cls: JClass,
    name: JString,
    description: JString,
    server_tag: JString,
    tag_icon: JString,
    vanity_slug: JString,
    icon_path: JString,
    banner_path: JString,
    extra_channels_json: JString,
    member_node_ids_json: JString,
) -> jstring {
    jni_guard(&mut env, |env| {
        let eng = get_engine()?;
        let n = str_arg(env, &name)?;
        let d = str_arg(env, &description)?;
        let tag = str_arg(env, &server_tag)?;
        let ticon = str_arg(env, &tag_icon)?;
        let slug = str_arg(env, &vanity_slug)?;
        let icon = str_arg(env, &icon_path)?;
        let banner = str_arg(env, &banner_path)?;
        let ch_raw = str_arg(env, &extra_channels_json)?;
        let mb_raw = str_arg(env, &member_node_ids_json)?;
        let extra_channels: Vec<ChannelCreateSpec> =
            serde_json::from_str(&ch_raw).unwrap_or_default();
        let members: Vec<String> = serde_json::from_str(&mb_raw).unwrap_or_default();
        eng.create_server(&n, &d, &tag, &ticon, &slug, &icon, &banner, extra_channels, members)
    })
}

#[no_mangle]
pub extern "system" fn Java_com_polskiewin_librechat_nativebridge_LibreChatNative_updateServerMetadata(
    mut env: JNIEnv,
    _cls: JClass,
    server_id: JString,
    name: JString,
    description: JString,
    server_tag: JString,
    tag_icon: JString,
    vanity_slug: JString,
    icon_path: JString,
    banner_path: JString,
) -> jstring {
    jni_guard(&mut env, |env| {
        let eng = get_engine()?;
        let sid = str_arg(env, &server_id)?;
        let n = str_arg(env, &name)?;
        let d = str_arg(env, &description)?;
        let tag = str_arg(env, &server_tag)?;
        let ticon = str_arg(env, &tag_icon)?;
        let slug = str_arg(env, &vanity_slug)?;
        let icon = str_arg(env, &icon_path)?;
        let banner = str_arg(env, &banner_path)?;
        eng.update_server_metadata(&sid, &n, &d, &tag, &ticon, &slug, &icon, &banner)
    })
}

#[no_mangle]
pub extern "system" fn Java_com_polskiewin_librechat_nativebridge_LibreChatNative_createServerChannel(
    mut env: JNIEnv,
    _cls: JClass,
    server_id: JString,
    name: JString,
    topic: JString,
    kind: JString,
) -> jstring {
    jni_guard(&mut env, |env| {
        let eng = get_engine()?;
        let sid = str_arg(env, &server_id)?;
        let n = str_arg(env, &name)?;
        let t = str_arg(env, &topic)?;
        let k = str_arg(env, &kind)?;
        eng.create_server_channel(&sid, &n, &t, &k)
    })
}

#[no_mangle]
pub extern "system" fn Java_com_polskiewin_librechat_nativebridge_LibreChatNative_setServerMemberRole(
    mut env: JNIEnv,
    _cls: JClass,
    server_id: JString,
    target_node_id: JString,
    role: JString,
) -> jstring {
    jni_guard(&mut env, |env| {
        let eng = get_engine()?;
        let sid = str_arg(env, &server_id)?;
        let tid = str_arg(env, &target_node_id)?;
        let r = str_arg(env, &role)?;
        eng.set_server_member_role(&sid, &tid, &r)
    })
}

#[no_mangle]
pub extern "system" fn Java_com_polskiewin_librechat_nativebridge_LibreChatNative_listServers(
    mut env: JNIEnv,
    _cls: JClass,
) -> jstring {
    jni_guard(&mut env, |_| get_engine()?.list_servers())
}

#[no_mangle]
pub extern "system" fn Java_com_polskiewin_librechat_nativebridge_LibreChatNative_syncServer(
    mut env: JNIEnv,
    _cls: JClass,
    server_id: JString,
) -> jstring {
    jni_guard(&mut env, |env| {
        let eng = get_engine()?;
        let sid = str_arg(env, &server_id)?;
        eng.sync_server(&sid)
    })
}

#[no_mangle]
pub extern "system" fn Java_com_polskiewin_librechat_nativebridge_LibreChatNative_buildMyInviteUrl(
    mut env: JNIEnv,
    _cls: JClass,
    vanity_slug: JString,
) -> jstring {
    jni_guard(&mut env, |env| {
        let eng = get_engine()?;
        let slug = str_arg(env, &vanity_slug)?;
        eng.build_my_invite_url(&slug)
    })
}

#[no_mangle]
pub extern "system" fn Java_com_polskiewin_librechat_nativebridge_LibreChatNative_buildServerInviteUrl(
    mut env: JNIEnv,
    _cls: JClass,
    server_id: JString,
) -> jstring {
    jni_guard(&mut env, |env| {
        let eng = get_engine()?;
        let sid = str_arg(env, &server_id)?;
        eng.build_server_invite_url(&sid)
    })
}

#[no_mangle]
pub extern "system" fn Java_com_polskiewin_librechat_nativebridge_LibreChatNative_parseDeepLinkInvite(
    mut env: JNIEnv,
    _cls: JClass,
    raw_url: JString,
) -> jstring {
    jni_guard(&mut env, |env| {
        let eng = get_engine()?;
        let url = str_arg(env, &raw_url)?;
        eng.parse_deep_link_invite(&url)
    })
}

#[no_mangle]
pub extern "system" fn Java_com_polskiewin_librechat_nativebridge_LibreChatNative_acceptDeepLinkInvite(
    mut env: JNIEnv,
    _cls: JClass,
    raw_url: JString,
) -> jstring {
    jni_guard(&mut env, |env| {
        let eng = get_engine()?;
        let url = str_arg(env, &raw_url)?;
        eng.accept_deep_link_invite(&url)
    })
}

#[no_mangle]
pub extern "system" fn Java_com_polskiewin_librechat_nativebridge_LibreChatNative_validateThemeJson(
    mut env: JNIEnv,
    _cls: JClass,
    raw_json: JString,
    allowed_themes_dir: JString,
    theme_dir: JString,
) -> jstring {
    jni_guard(&mut env, |env| {
        let raw = str_arg(env, &raw_json)?;
        let allowed = str_arg(env, &allowed_themes_dir)?;
        let tdir = str_arg(env, &theme_dir)?;
        let allowed_path = if allowed.trim().is_empty() {
            None
        } else {
            Some(std::path::Path::new(&allowed))
        };
        let theme_path = if tdir.trim().is_empty() {
            None
        } else {
            Some(std::path::Path::new(&tdir))
        };
        Ok(librechat_core::theme::parse_and_sanitize_theme_json(
            &raw,
            allowed_path,
            theme_path,
        ))
    })
}

#[no_mangle]
pub extern "system" fn Java_com_polskiewin_librechat_nativebridge_LibreChatNative_shutdownCore(
    _env: JNIEnv,
    _cls: JClass,
) {
    let _ = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| {
        if let Some(eng) = ENGINE.lock().take() {
            eng.shutdown();
        }
    }));
}
