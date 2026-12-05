#include <jni.h>
#include <chrono>
#include <cstdint>
#include <vector>
#include <algorithm>
#include <string>
#include <ostream>

static double nowMilliseconds() {
    return std::chrono::duration<double,std::milli>(std::chrono::steady_clock::now().time_since_epoch()).count();
}

extern "C" JNIEXPORT jstring JNICALL Java_org_classecho_app_EdgePerformance_bandwidth(JNIEnv* env,jclass clazz) {
    constexpr size_t bytes=128*1024*1024;
    std::vector<uint64_t> a(bytes/8),b(bytes/8);
    for(size_t i=0;i<a.size();i++)a[i]=6364136223846793005ULL*i+1;
    double gb[3][3]={};
    volatile uint64_t checksum=0;
    for(int r=0;r<3;r++) {
        double t=nowMilliseconds();uint64_t sum=0;for(size_t i=0;i<a.size();i++)sum+=a[i];
        gb[0][r]=(double)bytes/(nowMilliseconds()-t)/1e6;checksum+=sum;
        t=nowMilliseconds();std::fill(b.begin(),b.end(),r+1);
        gb[1][r]=(double)bytes/(nowMilliseconds()-t)/1e6;checksum+=b.back();
        t=nowMilliseconds();std::copy(a.begin(),a.end(),b.begin());
        gb[2][r]=2.0*bytes/(nowMilliseconds()-t)/1e6;checksum+=b.back();
    }
    std::string json="{\"buffer_bytes\":"+std::to_string(bytes)+",\"gbps\":[";
    for(int i=0;i<3;i++)for(int r=0;r<3;r++){json+=std::to_string(gb[i][r]);json+=(i==2&&r==2?"]":",");}
    json+=",\"results\":[{\"id\":\"B01\",\"operation\":\"sequential_read\",\"counted_bytes_per_iteration\":"+std::to_string(bytes)+",\"gbps\":["+std::to_string(gb[0][0])+","+std::to_string(gb[0][1])+","+std::to_string(gb[0][2])+"]},{\"id\":\"B02\",\"operation\":\"sequential_fill\",\"counted_bytes_per_iteration\":"+std::to_string(bytes)+",\"gbps\":["+std::to_string(gb[1][0])+","+std::to_string(gb[1][1])+","+std::to_string(gb[1][2])+"]},{\"id\":\"B03\",\"operation\":\"sequential_copy_read_plus_write\",\"counted_bytes_per_iteration\":"+std::to_string(2*bytes)+",\"gbps\":["+std::to_string(gb[2][0])+","+std::to_string(gb[2][1])+","+std::to_string(gb[2][2])+"]}]";
    json+=",\"checksum\":\""+std::to_string((unsigned long long)checksum)+"\"}";
    return env->NewStringUTF(json.c_str());
}
