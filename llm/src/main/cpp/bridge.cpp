#include <jni.h>
#include <llama.h>
#include <atomic>
#include <string>
#include <vector>
#include <stdexcept>
#include <algorithm>
#include <chrono>
static std::atomic<bool> stopped{false};
static std::chrono::steady_clock::time_point generationStarted;
static double firstTokenMilliseconds=-1;
static double promptProcessingMilliseconds=0;
static double generationMilliseconds=0;
static double totalGenerationMilliseconds=0;
static int inputTokenCount=0;
static int generatedTokenCount=0;
static long sessionCalls=0,sessionInputTokens=0,sessionOutputTokens=0;
static double sessionTTFTMs=0,sessionPromptMs=0,sessionDecodeMs=0,sessionWallMs=0;
static jstring str(JNIEnv* e, const std::string& s) {
    // Decode real UTF-8 through Java, including supplementary characters.
    jbyteArray bytes=e->NewByteArray(s.size()); e->SetByteArrayRegion(bytes,0,s.size(),(const jbyte*)s.data());
    jclass c=e->FindClass("java/lang/String");
    auto result=(jstring)e->NewObject(c,e->GetMethodID(c,"<init>","([BLjava/lang/String;)V"),bytes,e->NewStringUTF("UTF-8"));
    e->DeleteLocalRef(bytes); return result;
}
static std::string utf(JNIEnv* e,jstring s) {
    // JNI modified UTF-8 is sufficient for the BMP lecture text used by the model.
    const char* p=e->GetStringUTFChars(s,nullptr); std::string v(p); e->ReleaseStringUTFChars(s,p); return v;
}
static const char* grammar=R"GRAMMAR(
root ::= "{" ws "\"notes\"" ws ":" ws "[" ws (note (ws "," ws note)*)? ws "]" ws "," ws "\"tasks\"" ws ":" ws "[" ws (task (ws "," ws task)*)? ws "]" ws "}" ws
note ::= "{" ws "\"text\"" ws ":" ws string ws "," ws "\"quote\"" ws ":" ws string ws "," ws "\"segment\"" ws ":" ws integer ws "}"
task ::= "{" ws "\"title\"" ws ":" ws string ws "," ws "\"quote\"" ws ":" ws string ws "," ws "\"segment\"" ws ":" ws integer ws "," ws "\"due_phrase\"" ws ":" ws string ws "," ws "\"due_date\"" ws ":" ws date ws "}"
string ::= "\"" ([^"\\\x00-\x1F] | "\\" (["\\/bfnrt] | "u" [0-9a-fA-F]{4}))* "\""
date ::= "\"" ([0-9]{2} "-" [0-9]{2} "-" [0-9]{4})? "\""
integer ::= [0-9]+
ws ::= [ \t\n\r]*
)GRAMMAR";
static const char* emailGrammar=R"EMAIL(
root ::= "{" ws "\"summary\"" ws ":" ws string ws "," ws "\"source_ids\"" ws ":" ws "[" ws (integer (ws "," ws integer)*)? ws "]" ws "," ws "\"events\"" ws ":" ws "[]" ws "}" ws
integer ::= [0-9]+
string ::= "\"" ([^"\\\x00-\x1F] | "\\" (["\\/bfnrt] | "u" [0-9a-fA-F]{4}))* "\""
ws ::= [ \t\n\r]*
)EMAIL";
extern "C" JNIEXPORT jlong JNICALL Java_org_classecho_llm_LocalLlm_open(JNIEnv* e,jclass,jstring path) {
    stopped=false; llama_backend_init(); auto p=llama_model_default_params(); p.n_gpu_layers=0;
    sessionCalls=sessionInputTokens=sessionOutputTokens=0;sessionTTFTMs=sessionPromptMs=sessionDecodeMs=sessionWallMs=0;
    // Keep weights file-backed; CPU repacking otherwise allocates another model-sized buffer.
    p.load_mode=LLAMA_LOAD_MODE_MMAP; p.use_extra_bufts=false;
    p.progress_callback=[](float,void*) { return !stopped.load(); };
    return (jlong)llama_model_load_from_file(utf(e,path).c_str(),p);
}
static std::vector<llama_token> tokenize(llama_model* model,const std::string& s) {
    auto v=llama_model_get_vocab(model); int n=-llama_tokenize(v,s.data(),s.size(),nullptr,0,true,true);
    if(n<=0) return {}; std::vector<llama_token> t(n); llama_tokenize(v,s.data(),s.size(),t.data(),n,true,true); return t;
}
extern "C" JNIEXPORT jint JNICALL Java_org_classecho_llm_LocalLlm_tokens(JNIEnv* e,jclass,jlong h,jstring prompt) { return tokenize((llama_model*)h,utf(e,prompt)).size(); }
static jstring generateWithGrammar(JNIEnv* e,jlong h,jstring prompt,const char* rules) {
    generationStarted=std::chrono::steady_clock::now();
    firstTokenMilliseconds=-1;generatedTokenCount=0;inputTokenCount=0;totalGenerationMilliseconds=0;
    if(!h) return str(e,"ERROR: Model unavailable");
    auto* model=(llama_model*)h; auto v=llama_model_get_vocab(model); auto input=tokenize(model,utf(e,prompt));
    if(input.empty() || input.size()>1400) return str(e,"ERROR: Prompt exceeds token budget");
    auto p=llama_context_default_params(); p.n_ctx=3072; p.n_batch=256; p.n_ubatch=128; p.n_threads=4; p.n_threads_batch=4;
    p.abort_callback=[](void*) { return stopped.load(); };
    auto* ctx=llama_init_from_model(model,p); if(!ctx) return str(e,"ERROR: Context allocation failed");
    auto* sampler=llama_sampler_chain_init(llama_sampler_chain_default_params());
    auto* g=llama_sampler_init_grammar(v,rules,"root");
    if(!g) { llama_sampler_free(sampler); llama_free(ctx); return str(e,"ERROR: Grammar unavailable"); }
    llama_sampler_chain_add(sampler,g); llama_sampler_chain_add(sampler,llama_sampler_init_greedy());
    std::string out; bool failed=false,finished=false;
    for(size_t i=0;i<input.size() && !stopped;i+=256) {
        auto batch=llama_batch_get_one(input.data()+i,(int)std::min((size_t)256,input.size()-i));
        if(llama_decode(ctx,batch)!=0) { failed=true; break; }
    }
    for(int i=0;i<1024 && !failed && !stopped;i++) {
        // llama_sampler_sample already accepts the sampled token into the grammar.
        llama_token token=llama_sampler_sample(sampler,ctx,-1);
        if(firstTokenMilliseconds<0)firstTokenMilliseconds=std::chrono::duration<double,std::milli>(std::chrono::steady_clock::now()-generationStarted).count();
        if(llama_vocab_is_eog(v,token)) { finished=true; break; }
        char buf[256]; int n=llama_token_to_piece(v,token,buf,sizeof(buf),0,true);
        if(n<0) { failed=true; break; } out.append(buf,n);
        auto batch=llama_batch_get_one(&token,1); if(llama_decode(ctx,batch)!=0) { failed=true; break; }
        generatedTokenCount++;
    }
    auto perf=llama_perf_context(ctx);
    inputTokenCount=input.size();promptProcessingMilliseconds=perf.t_p_eval_ms;
    generationMilliseconds=perf.t_eval_ms;
    totalGenerationMilliseconds=std::chrono::duration<double,std::milli>(std::chrono::steady_clock::now()-generationStarted).count();
    sessionCalls++;sessionInputTokens+=inputTokenCount;sessionOutputTokens+=generatedTokenCount;
    sessionTTFTMs+=firstTokenMilliseconds;sessionPromptMs+=promptProcessingMilliseconds;
    sessionDecodeMs+=generationMilliseconds;sessionWallMs+=totalGenerationMilliseconds;
    llama_sampler_free(sampler); llama_free(ctx);
    if(stopped) return str(e,"ERROR: Cancelled");
    if(failed || !finished) return str(e,"ERROR: Incomplete model output");
    return str(e,out);
}
extern "C" JNIEXPORT jstring JNICALL Java_org_classecho_llm_LocalLlm_generate(JNIEnv* e,jclass,jlong h,jstring prompt) {return generateWithGrammar(e,h,prompt,grammar);}
extern "C" JNIEXPORT jstring JNICALL Java_org_classecho_llm_LocalLlm_composeEmail(JNIEnv* e,jclass,jlong h,jstring prompt) {return generateWithGrammar(e,h,prompt,emailGrammar);}
extern "C" JNIEXPORT jstring JNICALL Java_org_classecho_llm_LocalLlm_performance(JNIEnv* e,jclass) {
    std::string json="{\"timeToFirstTokenMs\":"+std::to_string(firstTokenMilliseconds)+",\"promptProcessingMs\":"+std::to_string(promptProcessingMilliseconds)+",\"generationMs\":"+std::to_string(generationMilliseconds)+",\"totalGenerationMs\":"+std::to_string(totalGenerationMilliseconds)+",\"inputTokens\":"+std::to_string(inputTokenCount)+",\"outputTokens\":"+std::to_string(generatedTokenCount)+",\"tokensPerSecond\":"+std::to_string(generationMilliseconds>0?generatedTokenCount*1000/generationMilliseconds:0)+",\"sessionCalls\":"+std::to_string(sessionCalls)+",\"sessionInputTokens\":"+std::to_string(sessionInputTokens)+",\"sessionOutputTokens\":"+std::to_string(sessionOutputTokens)+",\"sessionTimeToFirstTokenMs\":"+std::to_string(sessionTTFTMs)+",\"sessionPromptProcessingMs\":"+std::to_string(sessionPromptMs)+",\"sessionGenerationMs\":"+std::to_string(sessionDecodeMs)+",\"sessionTotalGenerationMs\":"+std::to_string(sessionWallMs)+",\"metricSemantics\":\"Latest generation: TTFT includes tokenization, context creation, prompt evaluation and first sampling; generationMs is llama decode including the token that produced EOG; totalGenerationMs adds JNI overhead and sampling. Session fields are completed-call totals since model open.\"}";
    return str(e,json);
}
extern "C" JNIEXPORT jstring JNICALL Java_org_classecho_llm_LocalLlm_composeEvents(JNIEnv* e,jclass,jlong h,jstring prompt,jlongArray eventIds) {
    jsize count=e->GetArrayLength(eventIds);
    if(count<1 || count>100)return str(e,"ERROR: Invalid event count");
    jlong* ids=e->GetLongArrayElements(eventIds,nullptr);
    std::string rules=R"R(root ::= "{" ws "\"summary\"" ws ":" ws "\"\"" ws "," ws "\"source_ids\"" ws ":" ws "[]" ws "," ws "\"events\"" ws ":" ws "[" ws )R";
    for(jsize i=0;i<count;i++) {
        if(i)rules+=" ws \",\" ws ";
        rules+=R"R("{" ws "\"id\"" ws ":" ws ")R"+std::to_string(ids[i])+R"R(" ws "," ws "\"title\"" ws ":" ws string ws "}")R";
    }
    e->ReleaseLongArrayElements(eventIds,ids,JNI_ABORT);
    rules+=R"R( ws "]" ws "}" ws
string ::= "\"" ([^"\\\x00-\x1F] | "\\" (["\\/bfnrt] | "u" [0-9a-fA-F]{4}))* "\""
ws ::= [ \t\n\r]*
)R";
    return generateWithGrammar(e,h,prompt,rules.c_str());
}
extern "C" JNIEXPORT void JNICALL Java_org_classecho_llm_LocalLlm_cancel(JNIEnv*,jclass) { stopped=true; }
extern "C" JNIEXPORT void JNICALL Java_org_classecho_llm_LocalLlm_close(JNIEnv*,jclass,jlong h) { if(h) llama_model_free((llama_model*)h); }
