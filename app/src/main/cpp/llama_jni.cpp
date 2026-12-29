#include <jni.h>
#include <android/log.h>
#include <llama.h>
#include <atomic>
#include <chrono>
#include <cmath>
#include <climits>
#include <cstdint>
#include <memory>
#include <mutex>
#include <string>
#include <vector>
#include "utf_convert.h"
#define LOG_TAG "TesltecLlama"
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#ifdef __OPTIMIZE__
static constexpr int kOptimizedBuild = 1;
#else
static constexpr int kOptimizedBuild = 0;
#endif
static long long elapsedMs(std::chrono::steady_clock::time_point since) {
  return std::chrono::duration_cast<std::chrono::milliseconds>(std::chrono::steady_clock::now()-since).count();
}
struct EngineHandle {
  llama_model *model=nullptr;
  llama_context *context=nullptr;
  llama_sampler *sampler=nullptr;
  std::mutex mutex;
  std::atomic<bool> cancelled{false};
};
static void throwState(JNIEnv *env,const char *message) {
  jclass errorClass=env->FindClass("java/lang/IllegalStateException");
  if(errorClass) env->ThrowNew(errorClass,message);
}
static std::string fromJString(JNIEnv *env,jstring value) {
  if(!value) return {};
  const jsize length=env->GetStringLength(value);
  const jchar *chars=env->GetStringChars(value,nullptr);
  if(!chars) return {};
  std::string out=utf16ToUtf8(reinterpret_cast<const char16_t *>(chars),static_cast<size_t>(length));
  env->ReleaseStringChars(value,chars); return out;
}
static jstring toJString(JNIEnv *env,const std::string &value) {
  const std::u16string wide=utf8ToUtf16(value);
  return env->NewString(reinterpret_cast<const jchar *>(wide.data()),static_cast<jsize>(wide.size()));
}
extern "C" JNIEXPORT jlong JNICALL
Java_ai_tesltec_app_runtime_NativeLlamaEngine_nativeLoad(JNIEnv *env,jobject,jstring path,jint nctx,jint threads) {
  const auto file=fromJString(env,path);
  if(file.empty()||nctx<512||nctx>8192||threads<1||threads>8) return 0;
  llama_backend_init();
  auto h=std::make_unique<EngineHandle>();
  auto mp=llama_model_default_params(); mp.n_gpu_layers=0;
  h->model=llama_model_load_from_file(file.c_str(),mp);
  if(!h->model) { LOGE("model load failed"); return 0; }
  auto cp=llama_context_default_params();
  cp.n_ctx=static_cast<uint32_t>(nctx); cp.n_batch=static_cast<uint32_t>(nctx); cp.n_ubatch=static_cast<uint32_t>(nctx < 512 ? nctx : 512);
  cp.n_threads=threads; cp.n_threads_batch=threads; cp.offload_kqv=false;
  h->context=llama_init_from_model(h->model,cp);
  if(!h->context) { llama_model_free(h->model); return 0; }
  h->sampler=llama_sampler_init_greedy();
  if(!h->sampler) { llama_free(h->context); llama_model_free(h->model); return 0; }
  LOGI("build optimized=%d threads=%d %s",kOptimizedBuild,static_cast<int>(threads),llama_print_system_info());
  return reinterpret_cast<jlong>(h.release());
}
extern "C" JNIEXPORT jint JNICALL
Java_ai_tesltec_app_runtime_NativeLlamaEngine_nativeCountTokens(JNIEnv *env,jobject,jlong raw,jstring rawPrompt) {
  auto *h=reinterpret_cast<EngineHandle *>(raw);
  if(!h) return -1;
  std::lock_guard<std::mutex> lock(h->mutex);
  const auto prompt=fromJString(env,rawPrompt);
  if(prompt.empty()||prompt.size()>512*1024) return -1;
  const auto *vocab=llama_model_get_vocab(h->model);
  int32_t count=llama_tokenize(vocab,prompt.c_str(),static_cast<int32_t>(prompt.size()),nullptr,0,true,true);
  if(count>=0) return count;
  std::vector<llama_token> tokens(static_cast<size_t>(-count));
  count=llama_tokenize(vocab,prompt.c_str(),static_cast<int32_t>(prompt.size()),tokens.data(),static_cast<int32_t>(tokens.size()),true,true);
  return count>=0 ? count : -1;
}
extern "C" JNIEXPORT jstring JNICALL
Java_ai_tesltec_app_runtime_NativeLlamaEngine_nativeGenerate(JNIEnv *env,jobject,jlong raw,jstring rawPrompt,jint maxTokens) {
  auto *h=reinterpret_cast<EngineHandle *>(raw);
  if(!h||maxTokens<1||maxTokens>1024) { LOGE("generation rejected: invalid handle or token limit"); throwState(env,"درخواست تولید متن معتبر نیست."); return nullptr; }
  std::lock_guard<std::mutex> lock(h->mutex);
  const auto prompt=fromJString(env,rawPrompt);
  if(prompt.empty()||prompt.size()>512*1024) { LOGE("generation rejected: empty or oversized prompt"); throwState(env,"متن ورودی خالی است یا از حد مجاز بزرگ‌تر است."); return nullptr; }
  const auto *vocab=llama_model_get_vocab(h->model);
  int32_t count=llama_tokenize(vocab,prompt.c_str(),static_cast<int32_t>(prompt.size()),nullptr,0,true,true);
  if(count>=0) { LOGE("prompt tokenization failed: count=%d",count); throwState(env,"تبدیل متن ورودی به توکن ناموفق بود."); return nullptr; }
  std::vector<llama_token> tokens(static_cast<size_t>(-count));
  count=llama_tokenize(vocab,prompt.c_str(),static_cast<int32_t>(prompt.size()),tokens.data(),static_cast<int32_t>(tokens.size()),true,true);
  if(count<=0||static_cast<uint32_t>(count)>=llama_n_ctx(h->context)-8) { LOGE("prompt exceeds context or tokenization failed: count=%d context=%u",count,llama_n_ctx(h->context)); throwState(env,"متن گفتگو از ظرفیت حافظهٔ مدل بیشتر است."); return nullptr; }
  tokens.resize(static_cast<size_t>(count));
  llama_memory_clear(llama_get_memory(h->context),true); llama_sampler_reset(h->sampler);
  auto batch=llama_batch_get_one(tokens.data(),static_cast<int32_t>(tokens.size()));
  const auto promptStart=std::chrono::steady_clock::now();
  const int32_t promptDecode=llama_decode(h->context,batch);
  const long long promptMs=elapsedMs(promptStart);
  if(promptDecode!=0) { LOGE("prompt decode failed: code=%d tokens=%zu n_ctx=%u n_batch=%u",promptDecode,tokens.size(),llama_n_ctx(h->context),llama_n_batch(h->context)); const std::string errorMessage="پردازش ورودی Qwen ناموفق شد؛ کد خطا: "+std::to_string(promptDecode); throwState(env,errorMessage.c_str()); return nullptr; }
  std::string output; std::vector<char> piece(16384);
  const auto outputStart=std::chrono::steady_clock::now(); int outputTokens=0;
  for(int i=0;i<maxTokens&&!h->cancelled.load();++i) {
    const auto token=llama_sampler_sample(h->sampler,h->context,-1);
    llama_sampler_accept(h->sampler,token);
    if(llama_vocab_is_eog(vocab,token)) break;
    ++outputTokens;
    const int32_t n=llama_token_to_piece(vocab,token,piece.data(),static_cast<int32_t>(piece.size()),0,true);
    if(n>0) output.append(piece.data(),static_cast<size_t>(n));
    else if(n<0) { LOGE("token-to-piece failed: code=%d",n); throwState(env,"تبدیل خروجی مدل به متن ناموفق بود."); return nullptr; }
    if(h->cancelled.load()) break;
    llama_token next=token; auto nextBatch=llama_batch_get_one(&next,1);
    const int32_t decodeCode=llama_decode(h->context,nextBatch);
    if(decodeCode!=0) { LOGE("generation decode failed: code=%d",decodeCode); throwState(env,"تولید متن در موتور محلی با خطای پردازش متوقف شد."); return nullptr; }
  }
  // Counts and durations only; prompt and answer text are never logged here.
  LOGI("inference prompt_tokens=%zu prompt_ms=%lld output_tokens=%d output_ms=%lld",tokens.size(),promptMs,outputTokens,elapsedMs(outputStart));
  if(h->cancelled.load()) { LOGE("generation cancelled"); throwState(env,"تولید پاسخ لغو شد."); return nullptr; }
  if(output.empty()) { LOGE("generation returned empty output"); throwState(env,"مدل محلی پاسخ متنی تولید نکرد."); return nullptr; }
  return toJString(env,output);
}
extern "C" JNIEXPORT void JNICALL
Java_ai_tesltec_app_runtime_NativeLlamaEngine_nativeResetCancel(JNIEnv *,jobject,jlong raw) {
  auto *h=reinterpret_cast<EngineHandle *>(raw); if(h) h->cancelled.store(false);
}
extern "C" JNIEXPORT void JNICALL
Java_ai_tesltec_app_runtime_NativeLlamaEngine_nativeCancel(JNIEnv *,jobject,jlong raw) {
  auto *h=reinterpret_cast<EngineHandle *>(raw); if(h) h->cancelled.store(true);
}
extern "C" JNIEXPORT void JNICALL
Java_ai_tesltec_app_runtime_NativeLlamaEngine_nativeClose(JNIEnv *,jobject,jlong raw) {
  auto *h=reinterpret_cast<EngineHandle *>(raw); if(!h) return;
  {
    std::lock_guard<std::mutex> lock(h->mutex);
    if(h->sampler) { llama_sampler_free(h->sampler); h->sampler=nullptr; }
    if(h->context) { llama_free(h->context); h->context=nullptr; }
    if(h->model) { llama_model_free(h->model); h->model=nullptr; }
  }
  delete h;
}


// Independent multilingual E5 encoder. It never shares Qwen's model/context handle.
struct E5EmbeddingHandle {
  llama_model *model = nullptr;
  llama_context *context = nullptr;
  std::mutex mutex;
  int32_t dimensions = 0;
};

extern "C" JNIEXPORT jlong JNICALL
Java_ai_tesltec_app_runtime_NativeE5Engine_nativeLoad(
    JNIEnv *env, jobject, jstring rawPath, jint contextSize, jint threads) {
  const auto file = fromJString(env, rawPath);
  if (file.empty() || contextSize < 128 || contextSize > 512 || threads < 1 || threads > 8) {
    throwState(env, "پارامترهای بارگذاری موتور E5 معتبر نیست.");
    return 0;
  }
  llama_backend_init();
  auto handle = std::make_unique<E5EmbeddingHandle>();
  auto modelParams = llama_model_default_params();
  modelParams.n_gpu_layers = 0;
  handle->model = llama_model_load_from_file(file.c_str(), modelParams);
  if (!handle->model) {
    LOGE("E5 model load failed");
    throwState(env, "بارگذاری مدل برداری E5 ناموفق بود.");
    return 0;
  }
  if (llama_model_has_encoder(handle->model) && llama_model_has_decoder(handle->model)) {
    LOGE("encoder-decoder models are not supported by the E5 embedding path");
    llama_model_free(handle->model);
    handle->model = nullptr;
    throwState(env, "مدل‌های encoder-decoder در مسیر برداری E5 پشتیبانی نمی‌شوند.");
    return 0;
  }
  handle->dimensions = llama_model_n_embd(handle->model);
  if (handle->dimensions != 384) {
    LOGE("unexpected E5 embedding dimension: %d", handle->dimensions);
    llama_model_free(handle->model);
    handle->model = nullptr;
    throwState(env, "ابعاد مدل E5 با مقدار معتبر ۳۸۴ مطابقت ندارد.");
    return 0;
  }
  auto contextParams = llama_context_default_params();
  contextParams.n_ctx = static_cast<uint32_t>(contextSize);
  contextParams.n_batch = static_cast<uint32_t>(contextSize);
  contextParams.n_ubatch = static_cast<uint32_t>(contextSize);
  contextParams.n_threads = threads;
  contextParams.n_threads_batch = threads;
  contextParams.pooling_type = LLAMA_POOLING_TYPE_MEAN;
  contextParams.attention_type = LLAMA_ATTENTION_TYPE_NON_CAUSAL;
  contextParams.embeddings = true;
  contextParams.offload_kqv = false;
  handle->context = llama_init_from_model(handle->model, contextParams);
  if (!handle->context) {
    llama_model_free(handle->model);
    handle->model = nullptr;
    throwState(env, "ساخت زمینهٔ مستقل موتور E5 ناموفق بود.");
    return 0;
  }
  return reinterpret_cast<jlong>(handle.release());
}

extern "C" JNIEXPORT jfloatArray JNICALL
Java_ai_tesltec_app_runtime_NativeE5Engine_nativeEmbed(
    JNIEnv *env, jobject, jlong rawHandle, jstring rawText) {
  auto *handle = reinterpret_cast<E5EmbeddingHandle *>(rawHandle);
  if (!handle) {
    throwState(env, "موتور E5 بارگذاری نشده است.");
    return nullptr;
  }
  std::lock_guard<std::mutex> lock(handle->mutex);
  const auto input = fromJString(env, rawText);
  if (input.empty() || input.size() > 64 * 1024) {
    throwState(env, "متن ورودی E5 خالی یا بیش از حد مجاز است.");
    return nullptr;
  }
  const auto *vocab = llama_model_get_vocab(handle->model);
  int32_t count = llama_tokenize(
      vocab, input.c_str(), static_cast<int32_t>(input.size()), nullptr, 0, true, false);
  if (count >= 0 || count == INT32_MIN) {
    LOGE("E5 tokenization sizing failed: %d", count);
    throwState(env, "توکن‌سازی ورودی E5 ناموفق بود.");
    return nullptr;
  }
  std::vector<llama_token> tokens(static_cast<size_t>(-count));
  count = llama_tokenize(
      vocab, input.c_str(), static_cast<int32_t>(input.size()),
      tokens.data(), static_cast<int32_t>(tokens.size()), true, false);
  if (count <= 0 || count > 512) {
    LOGE("E5 token count outside supported range: %d", count);
    throwState(env, "طول ورودی E5 باید بین ۱ تا ۵۱۲ توکن باشد.");
    return nullptr;
  }
  tokens.resize(static_cast<size_t>(count));
  auto batch = llama_batch_get_one(tokens.data(), count);
  const int32_t decodeResult = llama_decode(handle->context, batch);
  if (decodeResult != 0) {
    LOGE("E5 embedding decode execution failed: %d", decodeResult);
    throwState(env, "اجرای مسیر برداری مدل E5 ناموفق بود.");
    return nullptr;
  }
  const float *pooled = llama_get_embeddings_seq(handle->context, 0);
  if (!pooled) {
    LOGE("E5 mean-pooled embedding is unavailable");
    throwState(env, "بردار Mean Pooling از موتور E5 دریافت نشد.");
    return nullptr;
  }
  double normSquared = 0.0;
  for (int32_t i = 0; i < handle->dimensions; ++i) {
    if (!std::isfinite(pooled[i])) {
      throwState(env, "بردار E5 شامل مقدار غیرمعتبر است.");
      return nullptr;
    }
    normSquared += static_cast<double>(pooled[i]) * pooled[i];
  }
  if (!std::isfinite(normSquared) || normSquared <= 1e-20) {
    throwState(env, "نُرم بردار E5 صفر یا غیرمعتبر است.");
    return nullptr;
  }
  const double inverseNorm = 1.0 / std::sqrt(normSquared);
  jfloatArray output = env->NewFloatArray(handle->dimensions);
  if (!output) return nullptr;
  std::vector<jfloat> normalized(static_cast<size_t>(handle->dimensions));
  for (int32_t i = 0; i < handle->dimensions; ++i) {
    normalized[static_cast<size_t>(i)] = static_cast<jfloat>(pooled[i] * inverseNorm);
  }
  env->SetFloatArrayRegion(output, 0, handle->dimensions, normalized.data());
  return output;
}

extern "C" JNIEXPORT void JNICALL
Java_ai_tesltec_app_runtime_NativeE5Engine_nativeClose(
    JNIEnv *, jobject, jlong rawHandle) {
  auto *handle = reinterpret_cast<E5EmbeddingHandle *>(rawHandle);
  if (!handle) return;
  {
    std::lock_guard<std::mutex> lock(handle->mutex);
    if (handle->context) {
      llama_free(handle->context);
      handle->context = nullptr;
    }
    if (handle->model) {
      llama_model_free(handle->model);
      handle->model = nullptr;
    }
  }
  delete handle;
}
