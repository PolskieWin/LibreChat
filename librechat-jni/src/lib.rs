use std::sync::{Arc, OnceLock};

use jni::objects::{GlobalRef, JByteBuffer, JClass, JObject, JString, JValue};
use jni::sys::jstring;
use jni::{JNIEnv, JavaVM};
use parking_lot::Mutex;
use serde::Serialize;

use librechat_core::engine::LibreChatEngine;
use librechat_core::error::Result;

static ENGINE: Mutex<Option<Arc<LibreChatEngine>>> = Mutex::new(None);
static JVM_CELL: OnceLock<JavaVM> = OnceLock::new();
static LISTENER_REF: Mutex<Option<GlobalRef>> = Mutex::new(None);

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
        Err(err) => err_json(&err.to_string()),
    };
    env.new_string(text)
        .map(|s| s.into_raw())
        .unwrap_or(std::ptr::null_mut())
}

fn str_arg(env: &mut JNIEnv, s: &JString) -> Result<String> {
    if s.is_null() {
        return Ok(String::new());
    }
    env.get_string(s)
        .map(|js| js.into())
        .map_err(|e| librechat_core::error::LibreChatError::InvalidInput(format!("jni string: {e}")))
}

fn get_engine() -> Result<Arc<LibreChatEngine>> {
    ENGINE
        .lock()
        .clone()
        .ok_or_else(|| librechat_core::error::LibreChatError::Network("core not initialized".into()))
}

#[no_mangle]
pub extern "system" fn Java_com_polskiewin_librechat_nativebridge_LibreChatNative_initCore(
    mut env: JNIEnv,
    _cls: JClass,
    data_dir: JString,
    listener: JObject,
) -> jstring {
    let dir = match str_arg(&mut env, &data_dir) {
        Ok(d) => d,
        Err(e) => return result_to_jstring(&mut env, Result::<()>::Err(e)),
    };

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
        }
    });

    if ENGINE.lock().is_some() {
        return result_to_jstring(&mut env, Ok(true));
    }

    let res = LibreChatEngine::initialize(dir, callback).map(|eng| {
        *ENGINE.lock() = Some(Arc::new(eng));
        true
    });
    result_to_jstring(&mut env, res)
}

#[no_mangle]
pub extern "system" fn Java_com_polskiewin_librechat_nativebridge_LibreChatNative_getBootState(
    mut env: JNIEnv,
    _cls: JClass,
) -> jstring {
    let res = get_engine().and_then(|e| e.get_boot_state());
    result_to_jstring(&mut env, res)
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
    let res = (|| {
        let eng = get_engine()?;
        let u = str_arg(&mut env, &username)?;
        let d = str_arg(&mut env, &display_name)?;
        let p = str_arg(&mut env, &passphrase)?;
        let pr = str_arg(&mut env, &pronouns)?;
        let b = str_arg(&mut env, &bio)?;
        eng.sign_up(&u, &d, &p, &pr, &b)
    })();
    result_to_jstring(&mut env, res)
}

#[no_mangle]
pub extern "system" fn Java_com_polskiewin_librechat_nativebridge_LibreChatNative_loginUnlock(
    mut env: JNIEnv,
    _cls: JClass,
    passphrase: JString,
) -> jstring {
    let res = (|| {
        let eng = get_engine()?;
        let p = str_arg(&mut env, &passphrase)?;
        eng.login_unlock(&p)
    })();
    result_to_jstring(&mut env, res)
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
    let res = (|| {
        let eng = get_engine()?;
        let ph = str_arg(&mut env, &phrase)?;
        let u = str_arg(&mut env, &username)?;
        let d = str_arg(&mut env, &display_name)?;
        let np = str_arg(&mut env, &new_passphrase)?;
        eng.import_recovery_phrase(&ph, &u, &d, &np)
    })();
    result_to_jstring(&mut env, res)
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
    let res = (|| {
        let eng = get_engine()?;
        let ab = str_arg(&mut env, &armored_backup)?;
        let bp = str_arg(&mut env, &backup_passphrase)?;
        let lp = str_arg(&mut env, &local_passphrase)?;
        let u = str_arg(&mut env, &username)?;
        let d = str_arg(&mut env, &display_name)?;
        eng.import_armored_backup(&ab, &bp, &lp, &u, &d)
    })();
    result_to_jstring(&mut env, res)
}

#[no_mangle]
pub extern "system" fn Java_com_polskiewin_librechat_nativebridge_LibreChatNative_exportBackup(
    mut env: JNIEnv,
    _cls: JClass,
    passphrase: JString,
) -> jstring {
    let res = (|| {
        let eng = get_engine()?;
        let p = str_arg(&mut env, &passphrase)?;
        eng.export_backup(&p)
    })();
    result_to_jstring(&mut env, res)
}

#[no_mangle]
pub extern "system" fn Java_com_polskiewin_librechat_nativebridge_LibreChatNative_updateProfile(
    mut env: JNIEnv,
    _cls: JClass,
    display_name: JString,
    pronouns: JString,
    bio: JString,
    avatar_path: JString,
    banner_path: JString,
) -> jstring {
    let res = (|| {
        let eng = get_engine()?;
        let d = str_arg(&mut env, &display_name)?;
        let pr = str_arg(&mut env, &pronouns)?;
        let b = str_arg(&mut env, &bio)?;
        let av = str_arg(&mut env, &avatar_path)?;
        let bn = str_arg(&mut env, &banner_path)?;
        eng.update_profile(&d, &pr, &b, &av, &bn)
    })();
    result_to_jstring(&mut env, res)
}

#[no_mangle]
pub extern "system" fn Java_com_polskiewin_librechat_nativebridge_LibreChatNative_getMyEndpointTicket(
    mut env: JNIEnv,
    _cls: JClass,
) -> jstring {
    let res = get_engine().and_then(|e| e.get_my_endpoint_ticket());
    result_to_jstring(&mut env, res)
}

#[no_mangle]
pub extern "system" fn Java_com_polskiewin_librechat_nativebridge_LibreChatNative_connectPeerTicket(
    mut env: JNIEnv,
    _cls: JClass,
    ticket: JString,
) -> jstring {
    let res = (|| {
        let eng = get_engine()?;
        let t = str_arg(&mut env, &ticket)?;
        eng.connect_peer_ticket(&t)
    })();
    result_to_jstring(&mut env, res)
}

#[no_mangle]
pub extern "system" fn Java_com_polskiewin_librechat_nativebridge_LibreChatNative_listPeers(
    mut env: JNIEnv,
    _cls: JClass,
) -> jstring {
    let res = get_engine().and_then(|e| e.list_peers());
    result_to_jstring(&mut env, res)
}

#[no_mangle]
pub extern "system" fn Java_com_polskiewin_librechat_nativebridge_LibreChatNative_listConversations(
    mut env: JNIEnv,
    _cls: JClass,
) -> jstring {
    let res = get_engine().and_then(|e| e.list_conversations());
    result_to_jstring(&mut env, res)
}

#[no_mangle]
pub extern "system" fn Java_com_polskiewin_librechat_nativebridge_LibreChatNative_openOrCreateDm(
    mut env: JNIEnv,
    _cls: JClass,
    peer_node_id: JString,
) -> jstring {
    let res = (|| {
        let eng = get_engine()?;
        let id = str_arg(&mut env, &peer_node_id)?;
        eng.open_or_create_dm(&id)
    })();
    result_to_jstring(&mut env, res)
}

#[no_mangle]
pub extern "system" fn Java_com_polskiewin_librechat_nativebridge_LibreChatNative_createGroup(
    mut env: JNIEnv,
    _cls: JClass,
    title: JString,
    topic: JString,
    member_node_ids_json: JString,
) -> jstring {
    let res = (|| {
        let eng = get_engine()?;
        let t = str_arg(&mut env, &title)?;
        let tp = str_arg(&mut env, &topic)?;
        let members_raw = str_arg(&mut env, &member_node_ids_json)?;
        let members: Vec<String> = serde_json::from_str(&members_raw).unwrap_or_default();
        eng.create_group(&t, &tp, members)
    })();
    result_to_jstring(&mut env, res)
}

#[no_mangle]
pub extern "system" fn Java_com_polskiewin_librechat_nativebridge_LibreChatNative_joinGroupByInvite(
    mut env: JNIEnv,
    _cls: JClass,
    invite_code: JString,
) -> jstring {
    let res = (|| {
        let eng = get_engine()?;
        let code = str_arg(&mut env, &invite_code)?;
        eng.join_group_by_invite(&code)
    })();
    result_to_jstring(&mut env, res)
}

#[no_mangle]
pub extern "system" fn Java_com_polskiewin_librechat_nativebridge_LibreChatNative_listMessages(
    mut env: JNIEnv,
    _cls: JClass,
    conversation_id: JString,
    limit: jni::sys::jint,
) -> jstring {
    let res = (|| {
        let eng = get_engine()?;
        let cid = str_arg(&mut env, &conversation_id)?;
        eng.list_messages(&cid, limit.max(1) as usize)
    })();
    result_to_jstring(&mut env, res)
}

#[no_mangle]
pub extern "system" fn Java_com_polskiewin_librechat_nativebridge_LibreChatNative_sendMessage(
    mut env: JNIEnv,
    _cls: JClass,
    conversation_id: JString,
    body: JString,
    reply_to_id: JString,
) -> jstring {
    let res = (|| {
        let eng = get_engine()?;
        let cid = str_arg(&mut env, &conversation_id)?;
        let b = str_arg(&mut env, &body)?;
        let reply = str_arg(&mut env, &reply_to_id)?;
        let reply_opt = if reply.is_empty() { None } else { Some(reply) };
        eng.send_message(&cid, &b, reply_opt.as_deref())
    })();
    result_to_jstring(&mut env, res)
}

#[no_mangle]
pub extern "system" fn Java_com_polskiewin_librechat_nativebridge_LibreChatNative_sendTyping(
    mut env: JNIEnv,
    _cls: JClass,
    conversation_id: JString,
    is_typing: jni::sys::jboolean,
) -> jstring {
    let res = (|| {
        let eng = get_engine()?;
        let cid = str_arg(&mut env, &conversation_id)?;
        eng.send_typing(&cid, is_typing != 0)?;
        Ok(true)
    })();
    result_to_jstring(&mut env, res)
}

#[no_mangle]
pub extern "system" fn Java_com_polskiewin_librechat_nativebridge_LibreChatNative_markConversationRead(
    mut env: JNIEnv,
    _cls: JClass,
    conversation_id: JString,
) -> jstring {
    let res = (|| {
        let eng = get_engine()?;
        let cid = str_arg(&mut env, &conversation_id)?;
        eng.mark_conversation_read(&cid)?;
        Ok(true)
    })();
    result_to_jstring(&mut env, res)
}

#[no_mangle]
pub extern "system" fn Java_com_polskiewin_librechat_nativebridge_LibreChatNative_toggleReaction(
    mut env: JNIEnv,
    _cls: JClass,
    conversation_id: JString,
    message_id: JString,
    emoji: JString,
) -> jstring {
    let res = (|| {
        let eng = get_engine()?;
        let cid = str_arg(&mut env, &conversation_id)?;
        let mid = str_arg(&mut env, &message_id)?;
        let em = str_arg(&mut env, &emoji)?;
        eng.toggle_reaction(&cid, &mid, &em)?;
        Ok(true)
    })();
    result_to_jstring(&mut env, res)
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
    let res = (|| {
        let eng = get_engine()?;
        let cid = str_arg(&mut env, &conversation_id)?;
        let sp = str_arg(&mut env, &source_path)?;
        let fnm = str_arg(&mut env, &file_name)?;
        let mm = str_arg(&mut env, &mime_type)?;
        let cap = str_arg(&mut env, &caption)?;
        eng.send_file(&cid, &sp, &fnm, &mm, &cap)
    })();
    result_to_jstring(&mut env, res)
}

#[no_mangle]
pub extern "system" fn Java_com_polskiewin_librechat_nativebridge_LibreChatNative_resumeIncompleteTransfers(
    mut env: JNIEnv,
    _cls: JClass,
) -> jstring {
    let res = (|| {
        let eng = get_engine()?;
        eng.resume_incomplete_transfers()?;
        Ok(true)
    })();
    result_to_jstring(&mut env, res)
}

#[no_mangle]
pub extern "system" fn Java_com_polskiewin_librechat_nativebridge_LibreChatNative_startVoiceCall(
    mut env: JNIEnv,
    _cls: JClass,
    conversation_id: JString,
) -> jstring {
    let res = (|| {
        let eng = get_engine()?;
        let cid = str_arg(&mut env, &conversation_id)?;
        eng.start_voice_call(&cid)
    })();
    result_to_jstring(&mut env, res)
}

#[no_mangle]
pub extern "system" fn Java_com_polskiewin_librechat_nativebridge_LibreChatNative_endVoiceCall(
    mut env: JNIEnv,
    _cls: JClass,
) -> jstring {
    let res = get_engine().and_then(|e| e.end_voice_call());
    result_to_jstring(&mut env, res)
}

#[no_mangle]
pub extern "system" fn Java_com_polskiewin_librechat_nativebridge_LibreChatNative_setCallMuteDeafen(
    mut env: JNIEnv,
    _cls: JClass,
    muted: jni::sys::jboolean,
    deafened: jni::sys::jboolean,
) -> jstring {
    let res = get_engine().and_then(|e| e.set_call_mute_deafen(muted != 0, deafened != 0));
    result_to_jstring(&mut env, res)
}

#[no_mangle]
pub extern "system" fn Java_com_polskiewin_librechat_nativebridge_LibreChatNative_setScreenSharingState(
    mut env: JNIEnv,
    _cls: JClass,
    active: jni::sys::jboolean,
) -> jstring {
    let res = get_engine().and_then(|e| e.set_screen_sharing_state(active != 0));
    result_to_jstring(&mut env, res)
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
    let res = (|| {
        let eng = get_engine()?;
        let cid = str_arg(&mut env, &conversation_id)?;
        let cd = str_arg(&mut env, &codec)?;
        let ptr = env
            .get_direct_buffer_address(&nal_buffer)
            .map_err(|e| librechat_core::error::LibreChatError::Media(format!("direct buffer: {e}")))?;
        let cap = env
            .get_direct_buffer_capacity(&nal_buffer)
            .map_err(|e| librechat_core::error::LibreChatError::Media(format!("buffer cap: {e}")))?;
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
    })();
    result_to_jstring(&mut env, res)
}

#[no_mangle]
pub extern "system" fn Java_com_polskiewin_librechat_nativebridge_LibreChatNative_getCallState(
    mut env: JNIEnv,
    _cls: JClass,
) -> jstring {
    let res = get_engine().map(|e| e.get_call_state());
    result_to_jstring(&mut env, res)
}

#[no_mangle]
pub extern "system" fn Java_com_polskiewin_librechat_nativebridge_LibreChatNative_setPresenceStatus(
    mut env: JNIEnv,
    _cls: JClass,
    status: JString,
    custom_status: JString,
) -> jstring {
    let res = (|| {
        let eng = get_engine()?;
        let st = str_arg(&mut env, &status)?;
        let cs = str_arg(&mut env, &custom_status)?;
        eng.set_presence_status(&st, &cs)
    })();
    result_to_jstring(&mut env, res)
}

#[no_mangle]
pub extern "system" fn Java_com_polskiewin_librechat_nativebridge_LibreChatNative_deleteOwnMessage(
    mut env: JNIEnv,
    _cls: JClass,
    conversation_id: JString,
    message_id: JString,
    delete_attachment: jni::sys::jboolean,
) -> jstring {
    let res = (|| {
        let eng = get_engine()?;
        let cid = str_arg(&mut env, &conversation_id)?;
        let mid = str_arg(&mut env, &message_id)?;
        eng.delete_own_message(&cid, &mid, delete_attachment != 0)
    })();
    result_to_jstring(&mut env, res)
}

#[no_mangle]
pub extern "system" fn Java_com_polskiewin_librechat_nativebridge_LibreChatNative_blockPeer(
    mut env: JNIEnv,
    _cls: JClass,
    peer_node_id: JString,
    reason: JString,
) -> jstring {
    let res = (|| {
        let eng = get_engine()?;
        let pid = str_arg(&mut env, &peer_node_id)?;
        let rsn = str_arg(&mut env, &reason)?;
        eng.block_peer(&pid, &rsn)
    })();
    result_to_jstring(&mut env, res)
}

#[no_mangle]
pub extern "system" fn Java_com_polskiewin_librechat_nativebridge_LibreChatNative_unblockPeer(
    mut env: JNIEnv,
    _cls: JClass,
    peer_node_id: JString,
) -> jstring {
    let res = (|| {
        let eng = get_engine()?;
        let pid = str_arg(&mut env, &peer_node_id)?;
        eng.unblock_peer(&pid)
    })();
    result_to_jstring(&mut env, res)
}

#[no_mangle]
pub extern "system" fn Java_com_polskiewin_librechat_nativebridge_LibreChatNative_listBlockedPeers(
    mut env: JNIEnv,
    _cls: JClass,
) -> jstring {
    let res = get_engine().and_then(|e| e.list_blocked_peers());
    result_to_jstring(&mut env, res)
}

#[no_mangle]
pub extern "system" fn Java_com_polskiewin_librechat_nativebridge_LibreChatNative_shutdownCore(
    _env: JNIEnv,
    _cls: JClass,
) {
    if let Some(eng) = ENGINE.lock().take() {
        eng.shutdown();
    }
}
