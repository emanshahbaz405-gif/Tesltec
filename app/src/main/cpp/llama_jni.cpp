#include <jni.h>
#include <android/log.h>
#include <llama.h>
#include <atomic>
#include <cstdint>
#include <memory>
#include <mutex>
#include <string>
#include <vector>
#define LOG_TAG "TesltecLlama"
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)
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
  const char *chars=env->GetStringUTFChars(value,nullptr);
  if(!chars) return {};
  std::string out(chars); env->ReleaseStringUTFChars(value,chars); return out;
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
  cp.n_ctx=static_cast<uint32_t>(nctx); cp.n_batch=128; cp.n_ubatch=128;
  cp.n_threads=threads; cp.n_threads_batch=threads; cp.offload_kqv=false;
  h->context=llama_init_from_model(h->model,cp);
  if(!h->context) { llama_model_free(h->model); return 0; }
  h->sampler=llama_sampler_init_greedy();
  if(!h->sampler) { llama_free(h->context); llama_model_free(h->model); return 0; }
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
  const int32_t promptDecode=llama_decode(h->context,batch);
  if(promptDecode!=0) { LOGE("prompt decode failed: code=%d",promptDecode); throwState(env,"موتور محلی نتوانست متن ورودی را پردازش کند."); return nullptr; }
  std::string output; std::vector<char> piece(16384);
  for(int i=0;i<maxTokens&&!h->cancelled.load();++i) {
    const auto token=llama_sampler_sample(h->sampler,h->context,-1);
    llama_sampler_accept(h->sampler,token);
    if(llama_vocab_is_eog(vocab,token)) break;
    const int32_t n=llama_token_to_piece(vocab,token,piece.data(),static_cast<int32_t>(piece.size()),0,true);
    if(n>0) output.append(piece.data(),static_cast<size_t>(n));
    else if(n<0) { LOGE("token-to-piece failed: code=%d",n); throwState(env,"تبدیل خروجی مدل به متن ناموفق بود."); return nullptr; }
    if(h->cancelled.load()) break;
    llama_token next=token; auto nextBatch=llama_batch_get_one(&next,1);
    const int32_t decodeCode=llama_decode(h->context,nextBatch);
    if(decodeCode!=0) { LOGE("generation decode failed: code=%d",decodeCode); throwState(env,"تولید متن در موتور محلی با خطای پردازش متوقف شد."); return nullptr; }
  }
  if(h->cancelled.load()) { LOGE("generation cancelled"); throwState(env,"تولید پاسخ لغو شد."); return nullptr; }
  if(output.empty()) { LOGE("generation returned empty output"); throwState(env,"مدل محلی پاسخ متنی تولید نکرد."); return nullptr; }
  return env->NewStringUTF(output.c_str());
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
