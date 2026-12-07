use std::collections::{HashMap, VecDeque};
use std::sync::atomic::{AtomicBool, AtomicI16, AtomicU32, AtomicU64, AtomicUsize, Ordering};
use std::sync::Arc;

use parking_lot::{Mutex, RwLock};
use serde::{Deserialize, Serialize};
use tokio::sync::Notify;

use crate::crypto::now_ms;
use crate::error::{LibreChatError, Result};

pub const VOICE_SAMPLE_RATE: i32 = 48_000;
pub const VOICE_FRAME_SAMPLES: usize = 960; // 20 ms at 48 kHz mono
pub const MAX_OPUS_PACKET_BYTES: usize = 512;
const MAX_TX_OPUS_QUEUE: usize = 10;
const SPEAKING_RMS_THRESHOLD: f32 = 0.012;
const SPEAKING_HOLD_FRAMES: u32 = 12; // ~240 ms holdover prevents speech-pause flicker

#[derive(Debug, Clone, Serialize, Deserialize, Default, PartialEq, Eq)]
pub struct CallParticipantState {
    pub node_id: String,
    pub display_name: String,
    pub muted: bool,
    pub deafened: bool,
    pub screen_sharing: bool,
    pub speaking: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize, Default)]
pub struct CallStateSnapshot {
    pub active: bool,
    #[serde(default)]
    pub incoming_active: bool,
    #[serde(default)]
    pub local_node_id: String,
    pub call_id: String,
    pub conversation_id: String,
    pub title: String,
    pub muted: bool,
    pub deafened: bool,
    pub screen_sharing: bool,
    pub remote_screen_active: bool,
    pub participants: Vec<CallParticipantState>,
    pub started_at_ms: i64,
    pub mic_level: f32,
    #[serde(default)]
    pub state_seq: u64,
}

/// Lock-free SPSC PCM sample ring buffer bounding voice playout jitter latency.
pub struct SpscPcmRing {
    slots: Box<[AtomicI16]>,
    capacity: usize,
    head: AtomicUsize,
    tail: AtomicUsize,
}

impl SpscPcmRing {
    pub fn new(capacity: usize) -> Self {
        let mut vec = Vec::with_capacity(capacity);
        for _ in 0..capacity {
            vec.push(AtomicI16::new(0));
        }
        Self {
            slots: vec.into_boxed_slice(),
            capacity,
            head: AtomicUsize::new(0),
            tail: AtomicUsize::new(0),
        }
    }

    pub fn clear(&self) {
        let head = self.head.load(Ordering::Acquire);
        self.tail.store(head, Ordering::Release);
    }

    pub fn push_slice(&self, data: &[i16]) -> usize {
        let tail = self.tail.load(Ordering::Acquire);
        let mut head = self.head.load(Ordering::Relaxed);
        let used = head.wrapping_sub(tail);
        let avail = self.capacity.saturating_sub(used);
        let to_write = data.len().min(avail);
        for &sample in &data[..to_write] {
            self.slots[head % self.capacity].store(sample, Ordering::Relaxed);
            head = head.wrapping_add(1);
        }
        self.head.store(head, Ordering::Release);
        to_write
    }

    pub fn pop_slice(&self, out: &mut [i16]) -> usize {
        let head = self.head.load(Ordering::Acquire);
        let mut tail = self.tail.load(Ordering::Relaxed);
        let avail = head.wrapping_sub(tail);
        let to_read = out.len().min(avail);
        for slot in &mut out[..to_read] {
            *slot = self.slots[tail % self.capacity].load(Ordering::Relaxed);
            tail = tail.wrapping_add(1);
        }
        self.tail.store(tail, Ordering::Release);
        to_read
    }

    pub fn available(&self) -> usize {
        let head = self.head.load(Ordering::Acquire);
        let tail = self.tail.load(Ordering::Acquire);
        head.wrapping_sub(tail)
    }
}

#[cfg(target_os = "android")]
mod codec_impl {
    use super::*;

    pub struct OpusEncoderWrap {
        encoder: *mut opusic_sys::OpusEncoder,
    }

    unsafe impl Send for OpusEncoderWrap {}

    impl OpusEncoderWrap {
        pub fn new() -> Result<Self> {
            let mut enc_err = 0;
            let encoder = unsafe {
                opusic_sys::opus_encoder_create(
                    VOICE_SAMPLE_RATE,
                    1,
                    opusic_sys::OPUS_APPLICATION_VOIP as i32,
                    &mut enc_err,
                )
            };
            if encoder.is_null() || enc_err != opusic_sys::OPUS_OK as i32 {
                return Err(LibreChatError::Media(format!(
                    "opus_encoder_create failed: {enc_err}"
                )));
            }
            unsafe {
                opusic_sys::opus_encoder_ctl(
                    encoder,
                    opusic_sys::OPUS_SET_BITRATE_REQUEST,
                    32_000i32,
                );
                opusic_sys::opus_encoder_ctl(
                    encoder,
                    opusic_sys::OPUS_SET_INBAND_FEC_REQUEST,
                    1i32,
                );
                opusic_sys::opus_encoder_ctl(
                    encoder,
                    opusic_sys::OPUS_SET_PACKET_LOSS_PERC_REQUEST,
                    5i32,
                );
                opusic_sys::opus_encoder_ctl(
                    encoder,
                    opusic_sys::OPUS_SET_SIGNAL_REQUEST,
                    opusic_sys::OPUS_SIGNAL_VOICE,
                );
            }
            Ok(Self { encoder })
        }

        pub fn encode(&mut self, pcm: &[i16]) -> Result<Vec<u8>> {
            if pcm.len() != VOICE_FRAME_SAMPLES {
                return Err(LibreChatError::Media("invalid PCM frame size".into()));
            }
            let mut out = vec![0u8; MAX_OPUS_PACKET_BYTES];
            let len = unsafe {
                opusic_sys::opus_encode(
                    self.encoder,
                    pcm.as_ptr(),
                    VOICE_FRAME_SAMPLES as i32,
                    out.as_mut_ptr(),
                    out.len() as i32,
                )
            };
            if len < 0 {
                return Err(LibreChatError::Media(format!("opus_encode failed: {len}")));
            }
            out.truncate(len as usize);
            Ok(out)
        }
    }

    impl Drop for OpusEncoderWrap {
        fn drop(&mut self) {
            if !self.encoder.is_null() {
                unsafe { opusic_sys::opus_encoder_destroy(self.encoder) };
            }
        }
    }

    pub struct OpusDecoderWrap {
        decoder: *mut opusic_sys::OpusDecoder,
    }

    unsafe impl Send for OpusDecoderWrap {}

    impl OpusDecoderWrap {
        pub fn new() -> Result<Self> {
            let mut dec_err = 0;
            let decoder = unsafe {
                opusic_sys::opus_decoder_create(VOICE_SAMPLE_RATE, 1, &mut dec_err)
            };
            if decoder.is_null() || dec_err != opusic_sys::OPUS_OK as i32 {
                return Err(LibreChatError::Media(format!(
                    "opus_decoder_create failed: {dec_err}"
                )));
            }
            Ok(Self { decoder })
        }

        pub fn decode(&mut self, opus_packet: &[u8], out_pcm: &mut [i16]) -> Result<usize> {
            if out_pcm.len() < VOICE_FRAME_SAMPLES {
                return Err(LibreChatError::Media("decode buffer too small".into()));
            }
            let samples = unsafe {
                opusic_sys::opus_decode(
                    self.decoder,
                    opus_packet.as_ptr(),
                    opus_packet.len() as i32,
                    out_pcm.as_mut_ptr(),
                    VOICE_FRAME_SAMPLES as i32,
                    0,
                )
            };
            if samples < 0 {
                return Err(LibreChatError::Media(format!("opus_decode failed: {samples}")));
            }
            Ok(samples as usize)
        }
    }

    impl Drop for OpusDecoderWrap {
        fn drop(&mut self) {
            if !self.decoder.is_null() {
                unsafe { opusic_sys::opus_decoder_destroy(self.decoder) };
            }
        }
    }
}

#[cfg(not(target_os = "android"))]
mod codec_impl {
    use super::*;

    pub struct OpusEncoderWrap;
    impl OpusEncoderWrap {
        pub fn new() -> Result<Self> {
            Ok(Self)
        }
        pub fn encode(&mut self, pcm: &[i16]) -> Result<Vec<u8>> {
            let mut out = Vec::with_capacity(pcm.len() * 2);
            for &s in pcm {
                out.extend_from_slice(&s.to_le_bytes());
            }
            Ok(out)
        }
    }

    pub struct OpusDecoderWrap;
    impl OpusDecoderWrap {
        pub fn new() -> Result<Self> {
            Ok(Self)
        }
        pub fn decode(&mut self, opus_packet: &[u8], out_pcm: &mut [i16]) -> Result<usize> {
            let n = (opus_packet.len() / 2).min(out_pcm.len());
            for i in 0..n {
                out_pcm[i] = i16::from_le_bytes([opus_packet[i * 2], opus_packet[i * 2 + 1]]);
            }
            Ok(n)
        }
    }
}

/// Manages active P2P voice call Opus codec pipeline, jitter playout ring, and call state.
pub struct VoiceEngine {
    playout_ring: Arc<SpscPcmRing>,
    capture_accum: Mutex<Vec<i16>>,
    tx_opus_queue: Mutex<VecDeque<(Vec<u8>, bool)>>,
    tx_notify: Arc<Notify>,
    muted: Arc<AtomicBool>,
    deafened: Arc<AtomicBool>,
    rms_bits: Arc<AtomicU32>,
    speaking_hold: AtomicU32,
    seq_counter: AtomicU64,
    encoder: Mutex<Option<codec_impl::OpusEncoderWrap>>,
    decoder: Mutex<Option<codec_impl::OpusDecoderWrap>>,
    state: RwLock<CallStateSnapshot>,
    participants: RwLock<HashMap<String, CallParticipantState>>,
    participant_state_ts: RwLock<HashMap<String, i64>>,
}

impl VoiceEngine {
    pub fn new() -> Self {
        Self {
            playout_ring: Arc::new(SpscPcmRing::new(VOICE_SAMPLE_RATE as usize)),
            capture_accum: Mutex::new(Vec::with_capacity(VOICE_FRAME_SAMPLES * 2)),
            tx_opus_queue: Mutex::new(VecDeque::with_capacity(MAX_TX_OPUS_QUEUE)),
            tx_notify: Arc::new(Notify::new()),
            muted: Arc::new(AtomicBool::new(false)),
            deafened: Arc::new(AtomicBool::new(false)),
            rms_bits: Arc::new(AtomicU32::new(0f32.to_bits())),
            speaking_hold: AtomicU32::new(0),
            seq_counter: AtomicU64::new(0),
            encoder: Mutex::new(None),
            decoder: Mutex::new(None),
            state: RwLock::new(CallStateSnapshot::default()),
            participants: RwLock::new(HashMap::new()),
            participant_state_ts: RwLock::new(HashMap::new()),
        }
    }

    pub fn tx_notify(&self) -> &Arc<Notify> {
        &self.tx_notify
    }

    fn next_seq(&self) -> u64 {
        self.seq_counter.fetch_add(1, Ordering::AcqRel) + 1
    }

    pub fn start_call(
        &self,
        call_id: String,
        conversation_id: String,
        title: String,
        local_node_id: String,
        local_name: String,
    ) -> Result<CallStateSnapshot> {
        let enc = codec_impl::OpusEncoderWrap::new()?;
        let dec = codec_impl::OpusDecoderWrap::new()?;

        *self.encoder.lock() = Some(enc);
        *self.decoder.lock() = Some(dec);
        self.capture_accum.lock().clear();
        self.tx_opus_queue.lock().clear();
        self.playout_ring.clear();
        self.muted.store(false, Ordering::Release);
        self.deafened.store(false, Ordering::Release);
        self.rms_bits.store(0f32.to_bits(), Ordering::Release);
        self.speaking_hold.store(0, Ordering::Release);

        let same_conv = self.state.read().conversation_id == conversation_id;
        let mut parts = self.participants.write();
        if !same_conv {
            parts.clear();
            self.participant_state_ts.write().clear();
        }
        parts.insert(
            local_node_id.clone(),
            CallParticipantState {
                node_id: local_node_id.clone(),
                display_name: local_name,
                muted: false,
                deafened: false,
                screen_sharing: false,
                speaking: false,
            },
        );
        let any_remote_screen = parts
            .values()
            .any(|p| p.node_id != local_node_id && p.screen_sharing);
        let participants_vec: Vec<CallParticipantState> = parts.values().cloned().collect();
        drop(parts);

        let seq = self.next_seq();
        let mut st = self.state.write();
        *st = CallStateSnapshot {
            active: true,
            incoming_active: false,
            local_node_id,
            call_id,
            conversation_id,
            title,
            muted: false,
            deafened: false,
            screen_sharing: false,
            remote_screen_active: any_remote_screen,
            participants: participants_vec,
            started_at_ms: now_ms(),
            mic_level: 0.0,
            state_seq: seq,
        };
        Ok(st.clone())
    }

    pub fn stop_call(&self) -> CallStateSnapshot {
        *self.encoder.lock() = None;
        *self.decoder.lock() = None;
        self.capture_accum.lock().clear();
        self.tx_opus_queue.lock().clear();
        self.playout_ring.clear();
        self.muted.store(false, Ordering::Release);
        self.deafened.store(false, Ordering::Release);
        self.rms_bits.store(0f32.to_bits(), Ordering::Release);
        self.speaking_hold.store(0, Ordering::Release);
        self.participants.write().clear();
        self.participant_state_ts.write().clear();
        let seq = self.next_seq();
        let mut st = self.state.write();
        *st = CallStateSnapshot {
            state_seq: seq,
            ..Default::default()
        };
        st.clone()
    }

    pub fn decline_incoming_call(&self) -> CallStateSnapshot {
        let mut st = self.state.write();
        if !st.active {
            self.participants.write().clear();
            self.participant_state_ts.write().clear();
            let seq = self.next_seq();
            *st = CallStateSnapshot {
                state_seq: seq,
                ..Default::default()
            };
        }
        st.clone()
    }

    pub fn set_mute_deafen(
        &self,
        local_node_id: &str,
        muted: bool,
        deafened: bool,
    ) -> CallStateSnapshot {
        let effective_muted = muted || deafened;
        self.muted.store(effective_muted, Ordering::Release);
        self.deafened.store(deafened, Ordering::Release);
        if effective_muted {
            self.capture_accum.lock().clear();
            self.tx_opus_queue.lock().clear();
            self.rms_bits.store(0f32.to_bits(), Ordering::Release);
            self.speaking_hold.store(0, Ordering::Release);
        }
        if deafened {
            self.playout_ring.clear();
        }
        if let Some(me) = self.participants.write().get_mut(local_node_id) {
            me.muted = effective_muted;
            me.deafened = deafened;
            if effective_muted {
                me.speaking = false;
            }
        }
        let seq = self.next_seq();
        let mut st = self.state.write();
        st.muted = effective_muted;
        st.deafened = deafened;
        st.participants = self.participants.read().values().cloned().collect();
        st.mic_level = f32::from_bits(self.rms_bits.load(Ordering::Relaxed));
        st.state_seq = seq;
        st.clone()
    }

    pub fn set_local_screen_sharing(&self, local_node_id: &str, active: bool) -> CallStateSnapshot {
        let mut parts = self.participants.write();
        if let Some(me) = parts.get_mut(local_node_id) {
            me.screen_sharing = active;
        }
        let any_remote_screen = parts
            .values()
            .any(|p| p.node_id != local_node_id && p.screen_sharing);
        let participants_vec: Vec<CallParticipantState> = parts.values().cloned().collect();
        drop(parts);

        let seq = self.next_seq();
        let mut st = self.state.write();
        st.screen_sharing = active;
        st.remote_screen_active = any_remote_screen;
        st.participants = participants_vec;
        st.state_seq = seq;
        st.clone()
    }

    /// Authoritative remote call control state update (from reliable WireFrame/CallStateSync).
    #[allow(clippy::too_many_arguments)]
    pub fn apply_remote_call_sync(
        &self,
        node_id: &str,
        display_name: &str,
        call_id: &str,
        conversation_id: &str,
        in_call: bool,
        muted: bool,
        deafened: bool,
        screen_sharing: bool,
        updated_at_ms: i64,
    ) -> (CallStateSnapshot, bool) {
        if updated_at_ms > 0 {
            let mut ts_map = self.participant_state_ts.write();
            if let Some(&prev_ts) = ts_map.get(node_id) {
                if updated_at_ms < prev_ts {
                    return (self.snapshot(), false);
                }
            }
            ts_map.insert(node_id.to_string(), updated_at_ms);
        }

        let local_id = self.state.read().local_node_id.clone();
        let mut participant_changed = false;
        let any_remote_screen;
        let any_remote_left;
        let participants_vec;

        {
            let mut parts = self.participants.write();
            if in_call {
                let prev = parts.get(node_id).cloned();
                let effective_muted = muted || deafened;
                let entry = parts
                    .entry(node_id.to_string())
                    .or_insert_with(|| CallParticipantState {
                        node_id: node_id.to_string(),
                        display_name: display_name.to_string(),
                        ..Default::default()
                    });
                if !display_name.is_empty() {
                    entry.display_name = display_name.to_string();
                }
                entry.muted = effective_muted;
                entry.deafened = deafened;
                entry.screen_sharing = screen_sharing;
                if effective_muted {
                    entry.speaking = false;
                }
                participant_changed = prev.as_ref() != Some(entry);
            } else {
                self.participant_state_ts.write().remove(node_id);
                if parts.remove(node_id).is_some() {
                    participant_changed = true;
                }
            }
            any_remote_screen = parts
                .values()
                .any(|p| p.node_id != local_id && p.screen_sharing);
            any_remote_left = parts.values().any(|p| p.node_id != local_id);
            participants_vec = parts.values().cloned().collect();
        }

        let mut st = self.state.write();
        let prev_remote_screen = st.remote_screen_active;
        let prev_incoming = st.incoming_active;

        if !st.active {
            if in_call {
                st.incoming_active = true;
                if !call_id.is_empty() {
                    st.call_id = call_id.to_string();
                }
                if !conversation_id.is_empty() {
                    st.conversation_id = conversation_id.to_string();
                }
                if !display_name.is_empty() {
                    st.title = display_name.to_string();
                }
            } else if !any_remote_left {
                st.incoming_active = false;
                st.call_id.clear();
                st.conversation_id.clear();
                st.title.clear();
            }
        }

        st.remote_screen_active = any_remote_screen;
        st.participants = participants_vec;
        st.mic_level = f32::from_bits(self.rms_bits.load(Ordering::Relaxed));

        let changed = participant_changed
            || prev_remote_screen != st.remote_screen_active
            || prev_incoming != st.incoming_active;
        if changed {
            st.state_seq = self.next_seq();
        }
        (st.clone(), changed)
    }

    /// Updates remote speaking pulse from VoiceOpus without clobbering authoritative mute/deafen/screenshare flags.
    #[allow(clippy::too_many_arguments)]
    pub fn apply_remote_voice_activity(
        &self,
        node_id: &str,
        display_name: &str,
        call_id: &str,
        conversation_id: &str,
        fallback_muted: bool,
        fallback_deafened: bool,
        speaking: bool,
    ) -> (CallStateSnapshot, bool) {
        let local_id = self.state.read().local_node_id.clone();
        let mut participant_changed = false;
        let participants_vec;
        let any_remote_screen;

        {
            let mut parts = self.participants.write();
            if let Some(entry) = parts.get_mut(node_id) {
                let target_speaking = if entry.muted || entry.deafened { false } else { speaking };
                if entry.speaking != target_speaking {
                    entry.speaking = target_speaking;
                    participant_changed = true;
                }
                if !display_name.is_empty() && entry.display_name != display_name {
                    entry.display_name = display_name.to_string();
                    participant_changed = true;
                }
            } else {
                let effective_muted = fallback_muted || fallback_deafened;
                parts.insert(
                    node_id.to_string(),
                    CallParticipantState {
                        node_id: node_id.to_string(),
                        display_name: display_name.to_string(),
                        muted: effective_muted,
                        deafened: fallback_deafened,
                        screen_sharing: false,
                        speaking: !effective_muted && speaking,
                    },
                );
                participant_changed = true;
            }
            any_remote_screen = parts
                .values()
                .any(|p| p.node_id != local_id && p.screen_sharing);
            participants_vec = parts.values().cloned().collect();
        }

        let mut st = self.state.write();
        let prev_incoming = st.incoming_active;
        if !st.active {
            st.incoming_active = true;
            if !call_id.is_empty() && st.call_id.is_empty() {
                st.call_id = call_id.to_string();
            }
            if !conversation_id.is_empty() && st.conversation_id.is_empty() {
                st.conversation_id = conversation_id.to_string();
            }
            if !display_name.is_empty() && st.title.is_empty() {
                st.title = display_name.to_string();
            }
        }
        st.remote_screen_active = any_remote_screen;
        st.participants = participants_vec;
        st.mic_level = f32::from_bits(self.rms_bits.load(Ordering::Relaxed));

        let changed = participant_changed || prev_incoming != st.incoming_active;
        if changed {
            st.state_seq = self.next_seq();
        }
        (st.clone(), changed)
    }

    pub fn mark_remote_screen_active(&self, sender_node_id: &str, active: bool) -> (CallStateSnapshot, bool) {
        let mut st = self.state.write();
        if !st.local_node_id.is_empty() && st.local_node_id == sender_node_id {
            return (st.clone(), false);
        }
        let changed = st.remote_screen_active != active;
        if let Some(p) = self.participants.write().get_mut(sender_node_id) {
            p.screen_sharing = active;
        }
        st.remote_screen_active = active;
        st.participants = self.participants.read().values().cloned().collect();
        if changed {
            st.state_seq = self.next_seq();
        }
        (st.clone(), changed)
    }

    /// Feeds captured 48kHz mono PCM16 from Android AudioRecord, encodes 20ms Opus frames, and wakes TX loop.
    pub fn push_local_pcm_and_encode(&self, pcm: &[i16]) -> f32 {
        if pcm.is_empty() || !self.state.read().active {
            return 0.0;
        }
        if self.muted.load(Ordering::Acquire) || self.deafened.load(Ordering::Acquire) {
            self.capture_accum.lock().clear();
            self.tx_opus_queue.lock().clear();
            self.rms_bits.store(0f32.to_bits(), Ordering::Release);
            self.speaking_hold.store(0, Ordering::Release);
            return 0.0;
        }

        let mut sum_sq = 0f64;
        for &s in pcm {
            let f = f64::from(s) / 32768.0;
            sum_sq += f * f;
        }
        let rms = (sum_sq / pcm.len() as f64).sqrt() as f32;
        self.rms_bits.store(rms.to_bits(), Ordering::Release);

        let is_speaking = if rms >= SPEAKING_RMS_THRESHOLD {
            self.speaking_hold.store(SPEAKING_HOLD_FRAMES, Ordering::Release);
            true
        } else {
            let rem = self.speaking_hold.load(Ordering::Relaxed);
            if rem > 0 {
                self.speaking_hold.store(rem - 1, Ordering::Relaxed);
                true
            } else {
                false
            }
        };

        let mut frames_to_encode: Vec<[i16; VOICE_FRAME_SAMPLES]> = Vec::new();
        if pcm.len() == VOICE_FRAME_SAMPLES && self.capture_accum.lock().is_empty() {
            let mut arr = [0i16; VOICE_FRAME_SAMPLES];
            arr.copy_from_slice(pcm);
            frames_to_encode.push(arr);
        } else {
            let mut accum = self.capture_accum.lock();
            accum.extend_from_slice(pcm);
            while accum.len() >= VOICE_FRAME_SAMPLES {
                let mut arr = [0i16; VOICE_FRAME_SAMPLES];
                arr.copy_from_slice(&accum[..VOICE_FRAME_SAMPLES]);
                accum.drain(..VOICE_FRAME_SAMPLES);
                frames_to_encode.push(arr);
            }
        }

        if frames_to_encode.is_empty() {
            return rms;
        }

        let mut encoded_packets = Vec::with_capacity(frames_to_encode.len());
        {
            let mut enc_guard = self.encoder.lock();
            if let Some(encoder) = enc_guard.as_mut() {
                for frame in &frames_to_encode {
                    if let Ok(pkt) = encoder.encode(frame) {
                        encoded_packets.push((pkt, is_speaking));
                    }
                }
            }
        }

        if !encoded_packets.is_empty() {
            let mut q = self.tx_opus_queue.lock();
            for item in encoded_packets {
                if q.len() >= MAX_TX_OPUS_QUEUE {
                    q.pop_front();
                }
                q.push_back(item);
            }
            drop(q);
            self.tx_notify.notify_one();
        }
        rms
    }

    pub fn poll_tx_packet(&self) -> Option<(Vec<u8>, bool)> {
        if self.muted.load(Ordering::Acquire) || self.deafened.load(Ordering::Acquire) {
            self.tx_opus_queue.lock().clear();
            return None;
        }
        self.tx_opus_queue.lock().pop_front()
    }

    pub fn push_remote_opus_frame(&self, opus_packet: &[u8]) {
        if self.deafened.load(Ordering::Acquire) || !self.state.read().active {
            return;
        }
        let mut pcm = [0i16; VOICE_FRAME_SAMPLES];
        let decoded_samples = {
            let mut dec_guard = self.decoder.lock();
            match dec_guard.as_mut() {
                Some(decoder) => match decoder.decode(opus_packet, &mut pcm) {
                    Ok(n) => n,
                    Err(_) => return,
                },
                None => return,
            }
        };
        // Bound jitter buffer <= 200ms so remote speech stays real-time on cellular networks.
        if self.playout_ring.available() > VOICE_FRAME_SAMPLES * 10 {
            self.playout_ring.clear();
        }
        self.playout_ring.push_slice(&pcm[..decoded_samples]);
    }

    /// Reads PCM16 samples for Android AudioTrack playout, padding underruns cleanly with silence.
    pub fn pop_playout_pcm(&self, out_pcm: &mut [i16]) -> usize {
        if self.deafened.load(Ordering::Acquire) || !self.state.read().active {
            out_pcm.fill(0);
            self.playout_ring.clear();
            return 0;
        }
        let read = self.playout_ring.pop_slice(out_pcm);
        if read < out_pcm.len() {
            out_pcm[read..].fill(0);
        }
        read
    }

    pub fn snapshot(&self) -> CallStateSnapshot {
        let mut st = self.state.read().clone();
        st.mic_level = f32::from_bits(self.rms_bits.load(Ordering::Relaxed));
        st
    }
}
