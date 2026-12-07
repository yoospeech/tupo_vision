# Audio-Jev Tupo Vision: on-phone simultaneous interpretation design

Status: architecture and executable latency scenario, not an implemented local inference mode. Existing Gemini path remains unchanged. Target: Android phone paired with Ray-Ban Gen 2, not arbitrary model execution inside the glasses.

## Evidence and limitations

- Existing GeminiLive.kt: AudioRecord VOICE_COMMUNICATION, 16 kHz mono PCM16, AEC/NS, WebSocket, 24 kHz output, requested ~200 ms output buffer, server interruption flush. Android requested rate does not prove HFP negotiated wideband rate; log actual route and verify with device recordings.
- [Gemini 3.8 Live developer guide](https://docs.cloud.google.com/gemini-enterprise-agent-platform/models/guides/gemini-3-8-live): bidirectional WebSockets, low-latency multilingual native audio. [Live API reference](https://docs.cloud.google.com/gemini-enterprise-agent-platform/reference/models/live-api): automatic activity detection and client activity start/end when automatic detection is disabled. Check the exact API endpoint/model compatibility before enabling; do not assume hidden internal architecture or that translation must always wait for end-of-turn.
- [Qwen-Audio-Jev README](https://github.com/QwenAudio/Qwen-Audio-Jev): Tiny ~0.8B LM + ~160M audio encoder; 46 ms resident inference for a 5.68 s turn-completion example, 95.49% Smart Turn v3.2 accuracy; native 160 ms audio step demonstrated for speech activity/rolling SNR, not translation readiness. 46 ms is NOT an Android latency estimate. 20-language ID accuracy 40.10%, so Korean/custom routing needs validation.
- [StreamSpeech (ACL 2024)](https://aclanthology.org/2024.acl-long.485/): simultaneous policy and speech translation learned together; motivates learned read/write policy, not proof of Jev accuracy.
- [CA* (NAACL 2025)](https://aclanthology.org/2025.findings-naacl.393/): computation-aware measurement pitfalls. [ATD (2024)](https://doi.org/10.5715/jnlp.31.1049): target speech duration matters. [Long-form SimulS2ST (IWSLT 2026)](https://aclanthology.org/2026.iwslt-1.3/): alignment, YAAL and xCOMET; long-form backlog must be evaluated. [IWSLT simultaneous track](https://iwslt.org/2024/simultaneous): latency-quality tradeoff.
- [LiveKit EOT benchmark](https://github.com/livekit/eot-bench): compare false cutoffs at fixed delay, not only offline classification accuracy.

## Proposed architecture

One PCM capture owner (extract from GeminiLive.micLoop without changing baseline). No second AudioRecord or SpeechRecognizer competing for HFP. Keep AudioRouter / Frames / DAT device lifecycle. Frame timestamps monotonic; bounded ring buffer; never block capture on inference. Fan out PCM to lightweight VAD and local streaming ASR; call Jev only on candidate phrase boundaries or selected cadence. Local translation consumes stable ASR prefixes. TTS streams committed target segments; no rollback of already spoken audio. Separate capture and playback clocks; real HFP/AEC may constrain speaker audio and suppress the other party. Test wearer vs interlocutor and phone microphone separately.

Modes (proposed UI): GEMINI_BASELINE (unchanged), LOCAL_VAD, LOCAL_JEV_ENDPOINT, LOCAL_JEV_SIMUL, optionally HYBRID_JEV_GEMINI (ablation only, explicit cloud consent). Local mode must not require Gemini key, transmit audio or silently fall back to network. Disable unsupported camera/search in offline mode or mark unavailable. Keep source/target language explicit initially.

Interfaces (proposed): PcmFrame(timestampNs, samples, sampleRate); DecisionEngine.decide(audioPrefix, sourceLanguage, targetLanguage, question, criteria): Decision(action, confidence, audioEndNs); StreamingAsr.accept(frame): stable prefix + word timestamps; Translator.translate(uncommittedStableText, committedContext): text; StreamingTts.enqueue(segment, epoch); Controller controls commit cursor and epoch. Model runtimes and assets not yet integrated. Investigate official/community ONNX/GGUF support and Android JNI on target phone. 0.96B weights alone ~0.96 GB INT8 / 0.48 GB INT4 ideal; actual RAM and supported quantization unknown. Avoid concurrent heavyweight inference contention, measure RSS, thermal and sustained RTF. Candidate local ASR sherpa-onnx, offline MT or existing Gemma if locally installed, offline TTS with verified language voices; none assumed bundled.

## Policy

Start with known Noul turn completion and candidate custom Choice: question "Given speech heard so far, what should a Korean-to-English interpreter do?" criteria WAIT / COMMIT / END_TURN. Use prefix audio with bounded context and explicit direction; custom policy is unverified. Native streaming VAD is separate; initial policy can repeat non-streaming inference on prefix snapshots. Single worker, latest-wins, no unbounded queue. Reject stale epoch results and duplicate committed ranges. Require stable ASR prefix and high calibrated confidence, two consecutive positives if needed; conservative fallback at turn end. Do not use confidence as a guarantee of semantic correctness. Negation, numbers, verb-final Korean, repairs and names require extra lookahead. Compare against fixed wait-k and text-only stable-prefix policy; Jev must add value over cheaper baselines. For interpretation mode do not confuse interlocutor continuing speech with assistant invocation; interruption semantics differ from QA. For command mode, local interruption cancels pending output, increments epoch and flushes playback; echo/restart safety tests needed.

## Implementation map

- GeminiLive.kt: extract reusable capture interface; keep existing WebSocket path unchanged for A/B. Add monotonic baseline timing around PCM capture, first server audio, first write, interruption.
- Engine.kt: mode dispatch, lifecycle ownership, cancellation and UI updates; bypass Gemini auth in explicit local mode. Do not silently send local audio to Gemini.
- Voice.kt: reuse AudioRouter and verified offline TTS or replace with PCM streaming player; log negotiated route and measured output delay.
- New local/ modules: PcmCapture, DecisionEngine/JevRuntime, StreamingAsr, Translator, TranslationController, StreamingPlayback, LatencyTrace. Add test fakes before runtime integration.
- MainActivity.kt: baseline/local mode, language pair, explicit download status, logs. Keep permission and camera lifecycle.
- Benchmark replay uses identical PCM, recorded source boundaries and identical playback route. Report warm/cold separately; airplane mode validates offline.

## Simulation

Open experiments/jev_latency/index.html locally; no external libraries. Values are editable assumptions in ms, not measured numbers. Gemini is a turn-end scenario, not a claim about Gemini's real streaming translation. Default Gemini post-end delay = capture 60 + endpoint 400 + remaining network 80 + generation 350 + playback 80 = 970 ms. Network includes only residual delay after already streaming input. Local defaults: capture 60, Jev polling 320, decision 150, ASR tail 120, MT 180, TTS 100, playback 80, VAD 500. Ratio target/source playback length 0.9. Model uses fixed service durations, serial MT/TTS start-up resources and speaker queue; actual synthesis throughput, concurrent CPU contention, cold load, errors and corrections not modeled. Polling period expands when decision service exceeds hop; candidate boundaries are oracle annotations, not model predictions. ASR overlaps decision; local MT starts at max(decision ready, ASR ready, MT free). End-of-turn baseline chunks whole utterance; semantic policy chunks at supplied boundaries. No formal AL/ATD/YAAL computed by toy simulation.

Default simulated first audible output from source onset / playback completion, ms:

| duration | Gemini turn-end | Local VAD | Local Jev endpoint | Local Jev semantic |
|---|---:|---:|---:|---:|
| 2s | 2970 / 4770 | 2920 / 4720 | 2750 / 4550 | 2750 / 4550 |
| 6s | 6970 / 12370 | 6920 / 12320 | 6590 / 11990 | 3070 / 8470 |
| 12s | 12970 / 23770 | 12920 / 23720 | 12670 / 23470 | 3070 / 14890 |

Six-second example boundary 2.2s: captured 2260; decision starts 2560, completes 2710; ASR ready 2380; MT 2710–2890; TTS startup 2890–2990; playback starts 3070. First output 2.93 s before source end; 3.9 s earlier than assumed Gemini turn-end. This is conditional on safe early boundary and independent resources. Fast cloud, delayed local inference or no safe early prefix can reverse the result. Baseline actual Gemini may itself output before utterance end, in which case measure actual timeline. Change slider values to match hardware trace.

## Validation / milestones

1. Capture and replay 100+ consented Korean-English utterances with HFP and phone mic; include short command, long speech, code switching, clause-final negation, background noise, overlap. Add held-out speakers and long sessions.
2. Benchmark baseline Gemini actual first audible output / final playback time, endpoint delay, interruptions, audio gaps, and translation quality under matched input. For output time use loopback or hardware capture where possible, not just network event timestamps. Record p50/p95 and repeated trials; do not log sensitive raw audio by default.
3. Measure local VAD/ASR/MT/TTS independently; measure Jev on Android warm/cold, prefix-length sweep, quantized variant, real-time factor, concurrent workloads, sustained 20-minute power and thermal. No Android runtime or build validated in this design-only change.
4. Zero-shot Jev semantic readiness; collect labels with bilingual annotators and stable target-prefix checks. Report precision/recall, false cutoff and commit coverage at fixed latency. Fine-tune only if gap remains; train with audio prefixes, avoid future audio leakage, separate source speakers and sessions by split.
5. Compare 4 modes plus fixed wait-k/text-only policy. Real evaluation: first audible translation from source onset and end, aligned segment/token delay, ATD/YAAL, completion backlog; ASR-BLEU, COMET/xCOMET where appropriate, bilingual human adequacy, omissions/negation/name errors, and offline/privacy. Match quality before claiming latency win. Predefine win target (e.g. 20% lower p95 delay at non-inferior bilingual adequacy; user should choose actual margin), and publish failure cases.
