#include <jni.h>
#include <chrono>
#include <cstdint>
#include <vector>
#include <algorithm>

static double milliseconds() {
    return std::chrono::duration<double,std::milli>(std::chrono::steady_clock::now().time_since_epoch()).count();
}

extern "C" JNIEXPORT jstring JNICALL Java_org_classecho_app_EdgePerformance_benchmarkMemory(JNIEnv* env,jclass) {
    std::vector<uint64_t> source(8*1024*1024),target(source.size());
    for(size_t i=0;i<source.size();i++)source[i]=i*6364136223846793005ULL+1;
    double results[9];volatile uint64_t digest=0;
    for(int repetition=0;repetition<3;repetition++) {
        double start=milliseconds();uint64_t sum=0;
        for(size_t i=0;i<source.size();i++)sum+=source[i];
        results[repetition]=source.size()*8/(milliseconds()-start)/1e6;digest+=sum;
        start=milliseconds();std::fill(target.begin(),target.end(),repetition+1);
        results[3+repetition]=target.size()*8/(milliseconds()-start)/1e6;digest+=target.back();
        start=milliseconds();std::copy(source.begin(),source.end(),target.begin());
        results[6+repetition]=source.size()*16/(milliseconds()-start)/1e6;digest+=target.back();
    }
    std::string json="{\"bufferBytes\":67108864,\"iterationsPerCase\":3,\"countingBytes\":{\"B01\":67108864,\"B02\":67108864,\"B03\":134217728},\"gbps\":[";    for(int i=0;i<9;i++){if(i)json+=',';json+=std::to_string(results[i]);}
    json+="],\"checksum\":\""+std::to_string(digest)+"\"}";
    return env->NewStringUTF(json.c_str());
}
