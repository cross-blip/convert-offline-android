#define STBI_NO_HDR
#define STBI_NO_LINEAR
#define STBI_NO_STDIO
#define STBI_MAX_DIMENSIONS 32768
#define STB_IMAGE_IMPLEMENTATION
#include "stb_image.h"
#define STBI_WRITE_NO_STDIO
#define STB_IMAGE_WRITE_IMPLEMENTATION
#include "stb_image_write.h"
#include "webp/decode.h"
#include "webp/encode.h"
#include <algorithm>
#include <cmath>
#include <cstdint>
#include <cstring>
#include <stdexcept>
#include <string>
#include <vector>
using Bytes = std::vector<uint8_t>;
// The original spectrogram synthesizer sums one phase-shifted wave per row and
// overlaps consecutive time windows. Keep its float rounding and WAV dimensions.
Bytes spectrumAudio(const uint8_t *pixels,size_t length,int width,int height,int rate){
    constexpr int window=2048,hop=1024;
    constexpr double pi=3.14159265358979323846;
    if(width<=0||height<=0||rate<8000||uint64_t(width)*height*4!=length)
        throw std::runtime_error("Invalid spectrogram dimensions or sample rate");
    std::vector<float> sine(size_t(height)*window),cosine(sine.size());
    for(int y=0;y<height;y++){
        double frequency=double(y)/height*(rate/2.0);
        for(int s=0;s<window;s++){
            double angle=2*pi*frequency*(double(s)/rate);
            sine[size_t(y)*window+s]=std::sin(angle);
            cosine[size_t(y)*window+s]=std::cos(angle);
        }
    }
    std::vector<float> signal(size_t(width)*hop+window),frame(window);
    for(int x=0;x<width;x++){
        std::fill(frame.begin(),frame.end(),0);
        for(int y=0;y<height;y++){
            const uint8_t *px=pixels+4*(size_t(height-y-1)*width+x);
            unsigned magnitude=px[0]+(unsigned(px[1])<<8);
            if(!magnitude)continue;
            double amplitude=double(magnitude)/65535,phase=double(px[2])/255*(2*pi)-pi;
            double real=std::cos(phase),imag=std::sin(phase);
            const float *sinRow=sine.data()+size_t(y)*window,*cosRow=cosine.data()+size_t(y)*window;
            for(int s=0;s<window;s++)frame[s]+=amplitude*(cosRow[s]*real-sinRow[s]*imag);
        }
        for(int s=0;s<window;s++)signal[size_t(x)*hop+s]+=frame[s];
    }
    float peak=0;
    for(size_t s=0;s<std::min(signal.size(),size_t(width)*window);s++)peak=std::max(peak,std::abs(signal[s]));
    if(peak>0)for(float &sample:signal)sample/=peak;
    Bytes bytes(signal.size()*sizeof(float));
    std::memcpy(bytes.data(),signal.data(),bytes.size());
    return bytes;
}
static size_t pixelBytes(int w,int h) {
    if(w<=0||h<=0||uint64_t(w)*h>33554432)throw std::runtime_error("Invalid raster size");
    return size_t(w)*h*4;
}
Bytes decodeImage(const uint8_t *p,size_t len) {
    int w,h,channels; bool webp=WebPGetInfo(p,len,&w,&h);
    if(!webp&&!stbi_info_from_memory(p,len,&w,&h,&channels))throw std::runtime_error("Cannot identify image");
    size_t bytes=pixelBytes(w,h);Bytes out(8+bytes);
    std::memcpy(out.data(),&w,4);std::memcpy(out.data()+4,&h,4);
    if(webp){
        if(!WebPDecodeRGBAInto(p,len,out.data()+8,bytes,4*w))throw std::runtime_error("Invalid WebP");
    }else{
        uint8_t *rgba=stbi_load_from_memory(p,len,&w,&h,&channels,4);
        if(!rgba)throw std::runtime_error("Invalid image");
        std::memcpy(out.data()+8,rgba,bytes);stbi_image_free(rgba);
    }return out;
}
static void append(void *target,void *data,int n){
    auto &out=*static_cast<Bytes *>(target);auto p=static_cast<uint8_t*>(data);
    out.insert(out.end(),p,p+n);
}
Bytes encodeImage(const uint8_t *p,size_t length,int w,int h,const std::string &mime,double quality){
    if(pixelBytes(w,h)!=length)throw std::runtime_error("Unexpected image buffer");
    int q=std::isfinite(quality)&&quality>=0&&quality<=1?std::lround(100*quality):92;
    Bytes out;
    if(mime=="image/webp"){uint8_t *encoded=nullptr;size_t len=WebPEncodeRGBA(p,w,h,w*4,q,&encoded);
        if(!len)throw std::runtime_error("WebP encoding failed");
        out.assign(encoded,encoded+len);WebPFree(encoded);
    }else if(mime=="image/jpeg"){
        Bytes rgb(size_t(w)*h*3);
        for(size_t i=0;i<length/4;i++)for(int c=0;c<3;c++)rgb[i*3+c]=(p[i*4+c]*p[i*4+3]+127)/255;
        if(!stbi_write_jpg_to_func(append,&out,w,h,3,rgb.data(),std::max(1,q)))throw std::runtime_error("JPEG encoding failed");
    }else if(!stbi_write_png_to_func(append,&out,w,h,4,p,4*w))throw std::runtime_error("PNG encoding failed");
    return out;
}
