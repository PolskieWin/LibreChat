use std::collections::HashMap;
use std::sync::atomic::{AtomicBool, AtomicI16, AtomicU32, AtomicUsize, Ordering};
use std::sync::Arc;

use parking_lot::{Mutex, RwLock};
use serde::{Deserialize, Serialize};

use crate::crypto::now_ms;
use crate::error::{LibreChatError, Result};

pub const VOICE_SAMPLE_RATE: i32 = 48_000;
pub const VOICE_FRAME_SAMPLES: usize = 960; // 20 ms at 48 kHz mono
pub const MAX_OPUS_PACKET_BYTES: usize = 512;

#[derive(Debug, Clone, Serialize, Deserialize, Default)]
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
}

/// Wait-free lock-free SPSC PCM sample ring buffer safe for Oboe real-time callbacks.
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
mod android_audio {
    use super::*;
    use oboe::{
        AudioInputCallback, AudioInputStreamSafe, AudioOutputCallback, AudioOutputStreamSafe,
        AudioStream, AudioStreamAsync, AudioStreamBuilder, ContentType, DataCallbackResult, Input,
        InputPreset, Mono, Output, PerformanceMode, Usage,
    };

    pub struct OpusCodecPair {
        encoder: *mut opusic_sys::OpusEncoder,
        decoder: *mut opusic_sys::OpusDecoder,
    }

    // OpusEncoder and OpusDecoder instances are safe to move across threads while guarded by Mutex.
    unsafe impl Send for OpusCodecPair {}

    impl OpusCodecPair {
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
                    24_000i32,
                );
                opusic_sys::opus_encoder_ctl(
                    encoder,
                    opusic_sys::OPUS_SET_INBAND_FEC_REQUEST,
                    1i32,
                );
            }

            let mut dec_err = 0;
            let decoder = unsafe {
                opusic_sys::opus_decoder_create(VOICE_SAMPLE_RATE, 1, &mut dec_err)
            };
            if decoder.is_null() || dec_err != opusic_sys::OPUS_OK as i32 {
                unsafe { opusic_sys::opus_encoder_destroy(encoder) };
                return Err(LibreChatError::Media(format!(
                    "opus_decoder_create failed: {dec_err}"
                )));
            }

            Ok(Self { encoder, decoder })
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

    impl Drop for OpusCodecPair {
        fn drop(&mut self) {
            unsafe {
                if !self.encoder.is_null() {
                    opusic_sys::opus_encoder_destroy(self.encoder);
                }
                if !self.decoder.is_null() {
                    opusic_sys::opus_decoder_destroy(self.decoder);
                }
            }
        }
    }

    struct CaptureCallback {
        ring: Arc<SpscPcmRing>,
        muted: Arc<AtomicBool>,
        rms_bits: Arc<AtomicU32>,
    }

    impl AudioInputCallback for CaptureCallback {
        type FrameType = (i16, Mono);

        fn on_audio_ready(
            &mut self,
            _audio_stream: &mut dyn AudioInputStreamSafe,
            audio_data: &[i16],
        ) -> DataCallbackResult {
            if self.muted.load(Ordering::Relaxed) {
                self.rms_bits.store(0f32.to_bits(), Ordering::Relaxed);
                return DataCallbackResult::Continue;
            }
            let mut sum_sq = 0f64;
            for &s in audio_data {
                let f = f64::from(s) / 32768.0;
                sum_sq += f * f;
            }
            let rms = if audio_data.is_empty() {
                0f32
            } else {
                (sum_sq / audio_data.len() as f64).sqrt() as f32
            };
            self.rms_bits.store(rms.to_bits(), Ordering::Relaxed);
            self.ring.push_slice(audio_data);
            DataCallbackResult::Continue
        }
    }

    struct PlayoutCallback {
        ring: Arc<SpscPcmRing>,
        deafened: Arc<AtomicBool>,
    }

    impl AudioOutputCallback for PlayoutCallback {
        type FrameType = (i16, Mono);

        fn on_audio_ready(
            &mut self,
            _audio_stream: &mut dyn AudioOutputStreamSafe,
            audio_data: &mut [i16],
        ) -> DataCallbackResult {
            if self.deafened.load(Ordering::Relaxed) {
                audio_data.fill(0);
                self.ring.clear();
                return DataCallbackResult::Continue;
            }
            let read = self.ring.pop_slice(audio_data);
            if read < audio_data.len() {
                audio_data[read..].fill(0);
            }
            DataCallbackResult::Continue
        }
    }

    pub struct OboeStreams {
        input: Option<AudioStreamAsync<Input, CaptureCallback>>,
        output: Option<AudioStreamAsync<Output, PlayoutCallback>>,
    }

    impl OboeStreams {
        pub fn start(
            capture_ring: Arc<SpscPcmRing>,
            playout_ring: Arc<SpscPcmRing>,
            muted: Arc<AtomicBool>,
            deafened: Arc<AtomicBool>,
            rms_bits: Arc<AtomicU32>,
        ) -> Result<Self> {
            let mut input = AudioStreamBuilder::default()
                .set_input()
                .set_mono()
                .set_i16()
                .set_sample_rate(VOICE_SAMPLE_RATE)
                .set_frames_per_callback(VOICE_FRAME_SAMPLES as i32)
                .set_performance_mode(PerformanceMode::LowLatency)
                .set_shared()
                .set_input_preset(InputPreset::VoiceCommunication)
                .set_callback(CaptureCallback {
                    ring: capture_ring,
                    muted,
                    rms_bits,
                })
                .open_stream()
                .map_err(|e| LibreChatError::Media(format!("oboe input open failed: {e:?}")))?;

            let mut output = AudioStreamBuilder::default()
                .set_output()
                .set_mono()
                .set_i16()
                .set_sample_rate(VOICE_SAMPLE_RATE)
                .set_frames_per_callback(VOICE_FRAME_SAMPLES as i32)
                .set_performance_mode(PerformanceMode::LowLatency)
                .set_shared()
                .set_usage(Usage::VoiceCommunication)
                .set_content_type(ContentType::Speech)
                .set_callback(PlayoutCallback {
                    ring: playout_ring,
                    deafened,
                })
                .open_stream()
                .map_err(|e| LibreChatError::Media(format!("oboe output open failed: {e:?}")))?;

            let _ = output.start();
            let _ = input.start();

            Ok(Self {
                input: Some(input),
                output: Some(output),
            })
        }

        pub fn stop_all(&mut self) {
            if let Some(mut s) = self.input.take() {
                let _ = s.stop();
                let _ = s.close();
            }
            if let Some(mut s) = self.output.take() {
                let _ = s.stop();
                let _ = s.close();
            }
        }
    }

    impl Drop for OboeStreams {
        fn drop(&mut self) {
            self.stop_all();
        }
    }
}

#[cfg(not(target_os = "android"))]
mod android_audio {
    use super::*;

    pub struct OpusCodecPair;
    impl OpusCodecPair {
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
        pub fn decode(&mut self, opus_packet: &[u8], out_pcm: &mut [i16]) -> Result<usize> {
            let n = (opus_packet.len() / 2).min(out_pcm.len());
            for i in 0..n {
                out_pcm[i] = i16::from_le_bytes([opus_packet[i * 2], opus_packet[i * 2 + 1]]);
            }
            Ok(n)
        }
    }

    pub struct OboeStreams;
    impl OboeStreams {
        pub fn start(
            _capture_ring: Arc<SpscPcmRing>,
            _playout_ring: Arc<SpscPcmRing>,
            _muted: Arc<AtomicBool>,
            _deafened: Arc<AtomicBool>,
            _rms_bits: Arc<AtomicU32>,
        ) -> Result<Self> {
            Ok(Self)
        }
        pub fn stop_all(&mut self) {}
    }
}

/// Manages active P2P voice call audio pipeline (Oboe + Opus) and synchronized call state.
pub struct VoiceEngine {
    capture_ring: Arc<SpscPcmRing>,
    playout_ring: Arc<SpscPcmRing>,
    muted: Arc<AtomicBool>,
    deafened: Arc<AtomicBool>,
    rms_bits: Arc<AtomicU32>,
    codec: Mutex<Option<android_audio::OpusCodecPair>>,
    streams: Mutex<Option<android_audio::OboeStreams>>,
    state: RwLock<CallStateSnapshot>,
    participants: RwLock<HashMap<String, CallParticipantState>>,
}

impl VoiceEngine {
    pub fn new() -> Self {
        Self {
            capture_ring: Arc::new(SpscPcmRing::new(VOICE_SAMPLE_RATE as usize)),
            playout_ring: Arc::new(SpscPcmRing::new(VOICE_SAMPLE_RATE as usize)),
            muted: Arc::new(AtomicBool::new(false)),
            deafened: Arc::new(AtomicBool::new(false)),
            rms_bits: Arc::new(AtomicU32::new(0f32.to_bits())),
            codec: Mutex::new(None),
            streams: Mutex::new(None),
            state: RwLock::new(CallStateSnapshot::default()),
            participants: RwLock::new(HashMap::new()),
        }
    }

    pub fn start_call(
        &self,
        call_id: String,
        conversation_id: String,
        title: String,
        local_node_id: String,
        local_name: String,
    ) -> Result<CallStateSnapshot> {
        self.stop_call();
        self.capture_ring.clear();
        self.playout_ring.clear();
        self.muted.store(false, Ordering::Release);
        self.deafened.store(false, Ordering::Release);
        self.rms_bits.store(0f32.to_bits(), Ordering::Release);

        let codec = android_audio::OpusCodecPair::new()?;
        *self.codec.lock() = Some(codec);

        // Start Oboe audio I/O streams when permitted; surface clear error if audio permission is denied.
        match android_audio::OboeStreams::start(
            self.capture_ring.clone(),
            self.playout_ring.clone(),
            self.muted.clone(),
            self.deafened.clone(),
            self.rms_bits.clone(),
        ) {
            Ok(streams) => {
                *self.streams.lock() = Some(streams);
            }
            Err(err) => {
                *self.codec.lock() = None;
                return Err(err);
            }
        }

        let mut parts = self.participants.write();
        parts.clear();
        parts.insert(
            local_node_id.clone(),
            CallParticipantState {
                node_id: local_node_id,
                display_name: local_name,
                muted: false,
                deafened: false,
                screen_sharing: false,
                speaking: false,
            },
        );
        drop(parts);

        let mut st = self.state.write();
        *st = CallStateSnapshot {
            active: true,
            call_id,
            conversation_id,
            title,
            muted: false,
            deafened: false,
            screen_sharing: false,
            remote_screen_active: false,
            participants: self.participants.read().values().cloned().collect(),
            started_at_ms: now_ms(),
            mic_level: 0.0,
        };
        Ok(st.clone())
    }

    pub fn stop_call(&self) -> CallStateSnapshot {
        if let Some(mut streams) = self.streams.lock().take() {
            streams.stop_all();
        }
        *self.codec.lock() = None;
        self.capture_ring.clear();
        self.playout_ring.clear();
        self.participants.write().clear();
        let mut st = self.state.write();
        *st = CallStateSnapshot::default();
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
            self.capture_ring.clear();
            self.rms_bits.store(0f32.to_bits(), Ordering::Release);
        }
        if deafened {
            self.playout_ring.clear();
        }
        if let Some(me) = self.participants.write().get_mut(local_node_id) {
            me.muted = effective_muted;
            me.deafened = deafened;
        }
        let mut st = self.state.write();
        st.muted = effective_muted;
        st.deafened = deafened;
        st.participants = self.participants.read().values().cloned().collect();
        st.mic_level = f32::from_bits(self.rms_bits.load(Ordering::Relaxed));
        st.clone()
    }

    pub fn set_local_screen_sharing(&self, local_node_id: &str, active: bool) -> CallStateSnapshot {
        if let Some(me) = self.participants.write().get_mut(local_node_id) {
            me.screen_sharing = active;
        }
        let mut st = self.state.write();
        st.screen_sharing = active;
        st.participants = self.participants.read().values().cloned().collect();
        st.clone()
    }

    pub fn update_remote_participant(
        &self,
        node_id: &str,
        display_name: &str,
        in_call: bool,
        muted: bool,
        deafened: bool,
        screen_sharing: bool,
        speaking: bool,
    ) -> CallStateSnapshot {
        {
            let mut parts = self.participants.write();
            if in_call {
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
                entry.muted = muted;
                entry.deafened = deafened;
                entry.screen_sharing = screen_sharing;
                entry.speaking = speaking;
            } else {
                parts.remove(node_id);
            }
        }
        let any_remote_screen = self
            .participants
            .read()
            .values()
            .any(|p| p.node_id != node_id && p.screen_sharing || (p.node_id == node_id && p.screen_sharing));
        let mut st = self.state.write();
        st.remote_screen_active = any_remote_screen;
        st.participants = self.participants.read().values().cloned().collect();
        st.mic_level = f32::from_bits(self.rms_bits.load(Ordering::Relaxed));
        st.clone()
    }

    pub fn mark_remote_screen_active(&self, active: bool) -> CallStateSnapshot {
        let mut st = self.state.write();
        st.remote_screen_active = active;
        st.clone()
    }

    pub fn poll_encoded_tx_frame(&self) -> Option<Vec<u8>> {
        if self.muted.load(Ordering::Acquire) || self.deafened.load(Ordering::Acquire) {
            self.capture_ring.clear();
            return None;
        }
        if self.capture_ring.available() < VOICE_FRAME_SAMPLES {
            return None;
        }
        let mut pcm = [0i16; VOICE_FRAME_SAMPLES];
        let read = self.capture_ring.pop_slice(&mut pcm);
        if read < VOICE_FRAME_SAMPLES {
            return None;
        }
        let mut codec_guard = self.codec.lock();
        let codec = codec_guard.as_mut()?;
        codec.encode(&pcm).ok()
    }

    pub fn push_remote_opus_frame(&self, opus_packet: &[u8]) {
        if self.deafened.load(Ordering::Acquire) {
            return;
        }
        let mut pcm = [0i16; VOICE_FRAME_SAMPLES];
        let decoded_samples = {
            let mut codec_guard = self.codec.lock();
            match codec_guard.as_mut() {
                Some(codec) => match codec.decode(opus_packet, &mut pcm) {
                    Ok(n) => n,
                    Err(_) => return,
                },
                None => return,
            }
        };
        self.playout_ring.push_slice(&pcm[..decoded_samples]);
    }

    pub fn snapshot(&self) -> CallStateSnapshot {
        let mut st = self.state.read().clone();
        st.mic_level = f32::from_bits(self.rms_bits.load(Ordering::Relaxed));
        st
    }
}
