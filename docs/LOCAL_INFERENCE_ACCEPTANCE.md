# Local model inference acceptance

The local model is a private, user-provisioned GGUF file and is intentionally not committed to this public repository or embedded in routine CI artifacts.

## Automated device test

`LocalModelInferenceInstrumentedTest` exercises the real `LocalModelProvider` → JNI → llama.cpp path with two prompts:

- an exact English response token (`TESLTEC_INFERENCE_OK`);
- a simple Persian arithmetic response.

The test first calls `LocalModelRepository.isModelInstalled()`, which verifies the pinned model's expected size and SHA-256. If the verified model is absent, JUnit marks the test as assumption-skipped. This is expected on clean GitHub emulators and is **not** evidence that inference passed.

## Physical-device acceptance

Run the instrumented test on the POCO M4 Pro (Android 13, ARM64) after the model has already been downloaded and verified by Tesltec:

```bash
./gradlew :app:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=ai.tesltec.app.runtime.LocalModelInferenceInstrumentedTest
```

Record the app commit, device ABI/Android version, model SHA-256, test result, response text, elapsed time, and whether the device was offline. Do not report offline acceptance unless airplane mode was enabled and no remote provider was selected.

This test proves only basic local generation. Cancellation, restart/recovery, memory isolation, longer Persian reasoning, thermal behavior, peak memory, and sustained token throughput remain separate acceptance checks.
