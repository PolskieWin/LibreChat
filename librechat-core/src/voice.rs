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
        AudioApi, AudioInputCallback, AudioInputStreamSafe, AudioOutputCallback,
        AudioOutputStreamSafe, AudioStream, AudioStreamAsync, AudioStreamBuilder, ContentType,
        DataCallbackResult, Input, InputPreset, Mono, Output, PerformanceMode,
        SampleRateConversionQuality, Usage,
    };

    pub struct OpusEncoderWrap {
        encoder: *mut opusic_sys::OpusEncoder,
    }

    // OpusEncoder is thread-safe when guarded by a Mutex.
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
                    24_000i32,
                );
                opusic_sys::opus_encoder_ctl(
                    encoder,
                    opusic_sys::OPUS_SET_INBAND_FEC_REQUEST,
                    1i32,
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

    // OpusDecoder is thread-safe when guarded by a Mutex.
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

    fn open_input_stream(
        capture_ring: Arc<SpscPcmRing>,
        muted: Arc<AtomicBool>,
        rms_bits: Arc<AtomicU32>,
        perf: PerformanceMode,
        api: AudioApi,
    ) -> std::result::Result<AudioStreamAsync<Input, CaptureCallback>, oboe::Error> {
        AudioStreamBuilder::default()
            .set_input()
            .set_mono()
            .set_i16()
            .set_sample_rate(VOICE_SAMPLE_RATE)
            .set_sample_rate_conversion_quality(SampleRateConversionQuality::Medium)
            .set_performance_mode(perf)
            .set_audio_api(api)
            .set_shared()
            .set_input_preset(InputPreset::VoiceCommunication)
            .set_callback(CaptureCallback {
                ring: capture_ring,
                muted,
                rms_bits,
            })
            .open_stream()
    }

    fn open_output_stream(
        playout_ring: Arc<SpscPcmRing>,
        deafened: Arc<AtomicBool>,
        perf: PerformanceMode,
        api: AudioApi,
    ) -> std::result::Result<AudioStreamAsync<Output, PlayoutCallback>, oboe::Error> {
        AudioStreamBuilder::default()
            .set_output()
            .set_mono()
            .set_i16()
            .set_sample_rate(VOICE_SAMPLE_RATE)
            .set_sample_rate_conversion_quality(SampleRateConversionQuality::Medium)
            .set_performance_mode(perf)
            .set_audio_api(api)
            .set_shared()
            .set_usage(Usage::VoiceCommunication)
            .set_content_type(ContentType::Speech)
            .set_callback(PlayoutCallback {
                ring: playout_ring,
                deafened,
            })
            .open_stream()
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
            // Try AAudio/Unspecified LowLatency first; fall back to PerformanceMode::None and OpenSLES on vendor HAL quirks.
            let mut input = open_input_stream(
                capture_ring.clone(),
                muted.clone(),
                rms_bits.clone(),
                PerformanceMode::LowLatency,
                AudioApi::Unspecified,
            )
            .or_else(|_| {
                open_input_stream(
                    capture_ring.clone(),
                    muted.clone(),
                    rms_bits.clone(),
                    PerformanceMode::None,
                    AudioApi::Unspecified,
                )
            })
            .or_else(|_| {
                open_input_stream(
                    capture_ring,
                    muted,
                    rms_bits,
                    PerformanceMode::None,
                    AudioApi::OpenSLES,
                )
            })
            .map_err(|e| LibreChatError::Media(format!("oboe input open failed: {e:?}")))?;

            let mut output = open_output_stream(
                playout_ring.clone(),
                deafened.clone(),
                PerformanceMode::LowLatency,
                AudioApi::Unspecified,
            )
            .or_else(|_| {
                open_output_stream(
                    playout_ring.clone(),
                    deafened.clone(),
                    PerformanceMode::None,
                    AudioApi::Unspecified,
                )
            })
            .or_else(|_| {
                open_output_stream(
                    playout_ring,
                    deafened,
                    PerformanceMode::None,
                    AudioApi::OpenSLES,
                )
            })
            .map_err(|e| LibreChatError::Media(format!("oboe output open failed: {e:?}")))?;

            output
                .start()
                .map_err(|e| LibreChatError::Media(format!("oboe output start failed: {e:?}")))?;
            if let Err(err) = input.start() {
                let _ = output.stop();
                let _ = output.close();
                return Err(LibreChatError::Media(format!(
                    "oboe input start failed: {err:?}"
                )));
            }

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
    encoder: Mutex<Option<android_audio::OpusEncoderWrap>>,
    decoder: Mutex<Option<android_audio::OpusDecoderWrap>>,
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
            encoder: Mutex::new(None),
            decoder: Mutex::new(None),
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
        if let Some(mut streams) = self.streams.lock().take() {
            streams.stop_all();
        }
        *self.encoder.lock() = None;
        *self.decoder.lock() = None;
        self.capture_ring.clear();
        self.playout_ring.clear();
        self.muted.store(false, Ordering::Release);
        self.deafened.store(false, Ordering::Release);
        self.rms_bits.store(0f32.to_bits(), Ordering::Release);

        let enc = android_audio::OpusEncoderWrap::new()?;
        let dec = android_audio::OpusDecoderWrap::new()?;
        *self.encoder.lock() = Some(enc);
        *self.decoder.lock() = Some(dec);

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
                *self.encoder.lock() = None;
                *self.decoder.lock() = None;
                return Err(err);
            }
        }

        let same_conv = self.state.read().conversation_id == conversation_id;
        let mut parts = self.participants.write();
        if !same_conv {
            parts.clear();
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
        };
        Ok(st.clone())
    }

    pub fn stop_call(&self) -> CallStateSnapshot {
        if let Some(mut streams) = self.streams.lock().take() {
            streams.stop_all();
        }
        *self.encoder.lock() = None;
        *self.decoder.lock() = None;
        self.capture_ring.clear();
        self.playout_ring.clear();
        self.participants.write().clear();
        let mut st = self.state.write();
        *st = CallStateSnapshot::default();
        st.clone()
    }

    pub fn decline_incoming_call(&self) -> CallStateSnapshot {
        let mut st = self.state.write();
        if !st.active {
            self.participants.write().clear();
            *st = CallStateSnapshot::default();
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
        let mut parts = self.participants.write();
        if let Some(me) = parts.get_mut(local_node_id) {
            me.screen_sharing = active;
        }
        let any_remote_screen = parts
            .values()
            .any(|p| p.node_id != local_node_id && p.screen_sharing);
        let participants_vec: Vec<CallParticipantState> = parts.values().cloned().collect();
        drop(parts);

        let mut st = self.state.write();
        st.screen_sharing = active;
        st.remote_screen_active = any_remote_screen;
        st.participants = participants_vec;
        st.clone()
    }

    #[allow(clippy::too_many_arguments)]
    pub fn update_remote_participant(
        &self,
        node_id: &str,
        display_name: &str,
        call_id: &str,
        conversation_id: &str,
        in_call: bool,
        muted: bool,
        deafened: bool,
        screen_sharing: Option<bool>,
        speaking: bool,
    ) -> (CallStateSnapshot, bool) {
        let local_id = self.state.read().local_node_id.clone();
        let mut participant_changed = false;
        let any_remote_screen;
        let any_remote_left;
        let participants_vec;

        {
            let mut parts = self.participants.write();
            if in_call {
                let prev = parts.get(node_id).cloned();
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
                if let Some(ss) = screen_sharing {
                    entry.screen_sharing = ss;
                }
                entry.speaking = speaking;
                participant_changed = prev.as_ref() != Some(entry);
            } else if parts.remove(node_id).is_some() {
                participant_changed = true;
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
        (st.clone(), changed)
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
        let mut enc_guard = self.encoder.lock();
        let encoder = enc_guard.as_mut()?;
        encoder.encode(&pcm).ok()
    }

    pub fn push_remote_opus_frame(&self, opus_packet: &[u8]) {
        if self.deafened.load(Ordering::Acquire) {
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
        // Keep jitter buffer bounded to <= 200ms so latency stays tight on mobile networks.
        if self.playout_ring.available() > VOICE_FRAME_SAMPLES * 10 {
            self.playout_ring.clear();
        }
        self.playout_ring.push_slice(&pcm[..decoded_samples]);
    }

    pub fn snapshot(&self) -> CallStateSnapshot {
        let mut st = self.state.read().clone();
        st.mic_level = f32::from_bits(self.rms_bits.load(Ordering::Relaxed));
        st
    }
}
