# Local model inference acceptance

The local model is a private, user-provisioned GGUF file and is intentionally not committed to this public repository or embedded in routine CI artifacts.

## Automated device test

`LocalModelInferenceInstrumentedTest` exercises the real `LocalModelProvider` → JNI → llama.cpp path with three prompts:

- an exact English response token (`TESLTEC_INFERENCE_OK`);
- a simple Persian arithmetic response;
- a longer Persian prompt to exercise context-budget handling.

The test calls `LocalModelRepository.isModelInstalled()`, which verifies the pinned model's expected size and SHA-256. Missing or invalid model data is a hard test failure in this acceptance test; a skipped test is never counted as inference success. CI provisions the pinned model into the target app's private `filesDir` before running the Qwen acceptance suite.

## Physical-device acceptance

Run the instrumented test on the POCO M4 Pro (Android 13, ARM64) after the model has already been downloaded and verified by Tesltec:

```bash
./gradlew :app:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=ai.tesltec.app.runtime.LocalModelInferenceInstrumentedTest
```

Record the app commit, device ABI/Android version, model SHA-256, test result, response text, elapsed time, and whether the device was offline. Do not report offline acceptance unless airplane mode was enabled and no remote provider was selected.

This test proves only basic local generation. Cancellation, restart/recovery, memory isolation, longer Persian reasoning, thermal behavior, peak memory, and sustained token throughput remain separate acceptance checks.
