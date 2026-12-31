# Bangla Offline Speech Recognition Integration

## Goal

Add a fully on-device Bengali speech-to-text engine to Jarvis while preserving the existing foreground service, wake-word aliases, command router, and cloud AI fallback.

## Selected engine and model

- Runtime: sherpa-onnx Android/Kotlin API.
- Streaming model: `alphacep/vosk-model-small-streaming-bn`, packaged for sherpa-onnx as `sherpa-onnx-streaming-zipformer-bn-vosk-2026-02-09`.
- Model source: https://huggingface.co/alphacep/vosk-model-small-streaming-bn
- sherpa-onnx model documentation: https://k2-fsa.github.io/sherpa/onnx/pretrained_models/online-transducer/zipformer-transducer-models.html
- Model files in the documented package are approximately 90 MB FP32; an independently published INT8 conversion is about 27 MB. The INT8 conversion needs compatibility and accuracy testing before being selected for production.
- Model license: Apache-2.0 for the Alpha Cephei model. Verify the exact license and attribution of any quantized conversion before redistributing it.

## Integration stages

1. Add sherpa-onnx Android runtime and a model manager. Download the model only after the user chooses **বাংলা Offline Voice চালু**; store it under app-private files, verify download size/checksum, support resume/retry, and show storage usage.
2. Add a dedicated AudioRecord-based streaming recognizer using 16 kHz mono PCM. Do not run Android SpeechRecognizer and AudioRecord microphone capture at the same time.
3. Connect endpoint transcripts to the existing `processWords()` and `handleCommand()` router. Keep current wake words and conversation state.
4. Add explicit engine selection: Offline Bangla / Android online fallback / Automatic. Offline mode must never silently switch to network recognition.
5. Handle microphone permission, service lifecycle, audio focus, screen lock, battery restrictions, model-not-installed state, and recognizer errors. Keep a user-visible notification while the microphone foreground service is active.
6. Test on the target Motorola moto g64 5G: Bengali commands, Banglish, wake-word accuracy, endpoint latency, background/lock-screen behavior, battery use, and memory pressure. Only then enable by default.

## Important limitations

- The current Android `SpeechRecognizer` loop cannot simply be replaced by a dependency line. sherpa-onnx uses its own streaming microphone pipeline and requires careful microphone lifecycle integration.
- The 27 MB INT8 model is a third-party quantized build; its accuracy is not guaranteed to match the original. Benchmark it against the official model before shipping.
- Wake-word matching currently happens after speech-to-text. This first integration can recognize Bengali wake phrases offline, but it is not yet a dedicated low-power keyword-spotting engine.
- Local ASR only converts speech to text. Existing local phone commands can then execute offline; cloud AI, web search, and online weather still require internet.
