#include <jni.h>
#include "moss_transcribe_capi.h"
#include "transcript_parser.hpp"
#include "backend.hpp"
#include <cmath>
#include <cstdlib>
#include <atomic>
#include <fstream>
#include <vector>
#include <sstream>
#include <algorithm>
static std::atomic<bool> stopped{false};
static jstring result(JNIEnv* e,const std::string& s) {
    jbyteArray b=e->NewByteArray(s.size()); e->SetByteArrayRegion(b,0,s.size(),(const jbyte*)s.data());
    jclass c=e->FindClass("java/lang/String");
    auto r=(jstring)e->NewObject(c,e->GetMethodID(c,"<init>","([BLjava/lang/String;)V"),b,e->NewStringUTF("UTF-8")); e->DeleteLocalRef(b); return r;
}
static std::string quote(const char* text) {
    std::ostringstream o; o << '"';
    for(const unsigned char* p=(const unsigned char*)text;*p;p++) {
        if(*p=='"' || *p=='\\') o << '\\' << *p;
        else if(*p=='\n') o << "\\n"; else if(*p=='\r') o << "\\r"; else if(*p=='\t') o << "\\t";
        else if(*p>=32) o << *p;
    } o << '"'; return o.str();
}
extern "C" JNIEXPORT void JNICALL Java_org_classecho_app_Asr_cancel(JNIEnv*,jclass) { stopped=true; }
extern "C" JNIEXPORT void JNICALL Java_org_classecho_app_Asr_reset(JNIEnv*,jclass) { stopped=false; }
extern "C" JNIEXPORT jlong JNICALL Java_org_classecho_app_Asr_open(JNIEnv* e,jclass,jstring path) {
    setenv("MTD_DEVICE","cpu",1); setenv("MTD_THREADS","4",1);
    const char* p=e->GetStringUTFChars(path,nullptr);
    auto* ctx=moss_transcribe_capi_load(p); e->ReleaseStringUTFChars(path,p); return (jlong)ctx;
}
extern "C" JNIEXPORT jstring JNICALL Java_org_classecho_app_Asr_run(JNIEnv* e,jclass,jlong handle,jstring path,jlong begin,jlong end,jstring language,jint threads) {
    if(!handle) return result(e,"ERROR: MOSS model unavailable");
    const char* file=e->GetStringUTFChars(path,nullptr); std::ifstream f(file,std::ios::binary); e->ReleaseStringUTFChars(path,file);
    if(!f || begin<0 || end<=begin || end-begin>16000*310LL) return result(e,"ERROR: Invalid audio window");
    f.seekg(begin*2); std::vector<float> pcm; pcm.reserve(end-begin); int lo,hi;
    while((jlong)pcm.size()<end-begin && (lo=f.get())!=EOF && (hi=f.get())!=EOF) pcm.push_back((int16_t)(lo|hi<<8)/32768.0f);
    if((jlong)pcm.size()!=end-begin) return result(e,"ERROR: Incomplete audio window");
    if(stopped) return result(e,"ERROR: Cancelled");
    std::string count=std::to_string(std::max(1,(int)threads)); setenv("MTD_THREADS",count.c_str(),1);
    auto* ctx=(moss_transcribe_ctx*)handle;
    const char* requested=e->GetStringUTFChars(language,nullptr);
    // Explicit test mode only: forcing Latin output degraded the saved Urdu excerpt.
    bool model_default=std::string(requested)!="roman-test";e->ReleaseStringUTFChars(language,requested);
    const char* prompt="Transcribe this English and Urdu classroom audio faithfully, with timestamps and anonymous speaker labels in the format [start][S01]text[end]. Keep English in English. Write Urdu speech in Roman Urdu using Latin letters, not Devanagari or Arabic script. Preserve code-switching. Do not translate, summarize, or add words.";
    char* generated=moss_transcribe_capi_transcribe_pcm_prompt(ctx,pcm.data(),pcm.size(),16000,0,model_default?nullptr:prompt);
    if(!generated) return result(e,std::string("ERROR: ")+moss_transcribe_capi_last_error(ctx));
    std::string raw(generated); moss_transcribe_capi_free_string(generated);
    if(stopped) return result(e,"ERROR: Cancelled");
    auto segments=mt::parse_transcript(raw);
    if(segments.empty() && !raw.empty()) return result(e,"ERROR: MOSS output has no complete timestamped segments");
    std::ostringstream out; out << "{\"raw\":" << quote(raw.c_str()) << ",\"segments\":[";
    for(size_t i=0;i<segments.size();i++) {
        const auto& s=segments[i]; if(i) out << ',';
        out << "{\"start\":" << std::llround(s.start*1000) << ",\"end\":" << std::llround(s.end*1000)
            << ",\"speaker\":" << quote(s.speaker.c_str()) << ",\"text\":" << quote(s.text.c_str()) << '}';
    } out << "]}"; return result(e,out.str());
}

extern "C" JNIEXPORT void JNICALL Java_org_classecho_app_Asr_close(JNIEnv*,jclass,jlong handle) { if(handle) { moss_transcribe_capi_free((moss_transcribe_ctx*)handle); mt::release_scratch(); }; }
