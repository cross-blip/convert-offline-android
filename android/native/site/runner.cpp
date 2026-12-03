#include "hermes/VM/static_h.h"
#include "hermes/hermes.h"
#include "jsi/jsi.h"
#include <algorithm>
#include <cmath>
#include <cstdio>
#include <cstring>
#include <fstream>
#include <memory>
#include <stdexcept>
#include <string>
#include <vector>
#include <sys/resource.h>
#include <unistd.h>

namespace jsi = facebook::jsi;
using Bytes = std::vector<uint8_t>;
Bytes decodeImage(const uint8_t *, size_t);
Bytes spectrumAudio(const uint8_t *,size_t,int,int,int);
Bytes encodeImage(const uint8_t *, size_t, int, int, const std::string &, double);
#include "units.h"

namespace {
constexpr size_t maxInput = 512u << 20;
class Buffer final : public jsi::MutableBuffer {
    Bytes data_;
public:
    explicit Buffer(Bytes data) : data_(std::move(data)) {}
    size_t size() const override { return data_.size(); }
    uint8_t *data() override { return data_.data(); }
};
Bytes read(const char *path, size_t limit) {
    std::ifstream in(path, std::ios::binary | std::ios::ate);
    auto length = in.tellg();
    if (!in || length < 0 || static_cast<uint64_t>(length) > limit)
        throw std::runtime_error("Cannot read input or input exceeds memory limit");
    Bytes data(static_cast<size_t>(length));
    in.seekg(0);
    if (length && !in.read(reinterpret_cast<char *>(data.data()), length))
        throw std::runtime_error("Incomplete input");
    return data;
}
void write(const std::string &path, const uint8_t *data, size_t length) {
    std::ofstream out(path,std::ios::binary);
    out.write(reinterpret_cast<const char *>(data),length);
    out.close();
    if (!out) throw std::runtime_error("Cannot save output");
}
size_t integer(const jsi::Value &v, size_t max) {
    double n=v.asNumber();
    if (!std::isfinite(n)||n<0||n>max||std::floor(n)!=n)
        throw std::runtime_error("Invalid native argument");
    return static_cast<size_t>(n);
}
jsi::Value buffer(jsi::Runtime &r, Bytes data) {
    return jsi::ArrayBuffer(r, std::make_shared<Buffer>(std::move(data)));
}
template<typename Function>
void bind(jsi::Runtime &r, const char *name, int argc, Function callback) {
    r.global().setProperty(r,name,jsi::Function::createFromHostFunction(r,jsi::PropNameID::forAscii(r,name),argc,
        [argc,callback](jsi::Runtime &rt,const jsi::Value &,const jsi::Value *args,size_t count)->jsi::Value {
            if(count!=static_cast<size_t>(argc)) throw jsi::JSError(rt,"Invalid native call");
            try {return callback(rt,args);}
            catch(const std::exception &e){throw jsi::JSError(rt,e.what());}
        }));
}
int execute(const std::string &group) {
    SHUnitCreator creator = findUnit(group);
    if(!creator) throw std::runtime_error("Unknown conversion module");
    char name[]="convert"; char *args[]={name,nullptr};
    auto runtime=std::unique_ptr<SHRuntime,decltype(&_sh_done)>(_sh_init(1,args),_sh_done);
    if(!runtime) throw std::runtime_error("Native runtime initialization failed");
    auto &rt=*_sh_get_hermes_runtime(runtime.get());
    bool done=false,failed=false;
    size_t count=0,total=0;
    bind(rt,"siteMeta",0,[](auto &r,auto){auto b=read("job.json",4u<<20);return jsi::String::createFromUtf8(r,b.data(),b.size());});
    bind(rt,"siteRead",1,[](auto &r,auto a) {return buffer(r,read(("source-"+std::to_string(integer(a[0],65535))).c_str(),maxInput));});
    bind(rt,"siteAsset",1,[](auto &r,auto a){
        auto file=a[0].asString(r).utf8(r);
        if(file.empty()||file.size()>128||file.find_first_not_of("ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789_-.")!=std::string::npos||file[0]=='.')
            throw std::runtime_error("Unknown asset");
        return buffer(r,read(("asset-"+file).c_str(),maxInput));
    });
    bind(rt,"siteFont",1,[](auto &r,auto a){std::string name=a[0].asString(r).utf8(r);
        if(name=="Bravura"||name=="Academico")return buffer(r,read(("font-"+name+".ttf").c_str(),32u<<20));
        const char *paths[]={"/system/fonts/Roboto-Regular.ttf","/system/fonts/RobotoStatic-Regular.ttf","/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf"};
        for(const char *p:paths) if(access(p,R_OK)==0)return buffer(r,read(p,32u<<20));
        throw std::runtime_error("Default font unavailable");});
    bind(rt,"siteWrite",4,[&](auto &r,auto a){
        if(integer(a[0],65535)!=count++) throw std::runtime_error("Invalid output order");
        auto data=a[1].asObject(r).getArrayBuffer(r);
        size_t offset=integer(a[2],data.size(r)), len=integer(a[3],data.size(r)-offset);
        if(len>maxInput || total+len>(uint64_t(2)<<30))throw std::runtime_error("Result too large");
        total+=len;write("out-"+std::to_string(count-1),data.data(r)+offset,len);return jsi::Value::undefined();
    });
    bind(rt,"siteEncode",5,[](auto &r,auto a){
        auto b=a[0].asObject(r).getArrayBuffer(r);return buffer(r,encodeImage(b.data(r),b.size(r),integer(a[1],32768),integer(a[2],32768),a[3].asString(r).utf8(r),a[4].asNumber()));
    });
    bind(rt,"siteDecode",1,[](auto &r,auto a){auto b=a[0].asObject(r).getArrayBuffer(r);return buffer(r,decodeImage(b.data(r),b.size(r)));});
    bind(rt,"siteSpectrumAudio",4,[](auto &r,auto a){
        auto b=a[0].asObject(r).getArrayBuffer(r);
        return buffer(r,spectrumAudio(b.data(r),b.size(r),integer(a[1],32768),integer(a[2],32768),integer(a[3],96000)));
    });
    bind(rt,"siteFinish",1,[&](auto &r,auto a){
        std::string json=a[0].asString(r).utf8(r);
        if(done || !count || json.size()>(8u<<20))throw std::runtime_error("Invalid result list");
        write("results.json",reinterpret_cast<const uint8_t*>(json.data()),json.size());done=true;return jsi::Value::undefined();
    });
    bind(rt,"siteFail",1,[&](auto &r,auto a){
        failed=true;auto message=a[0].asString(r).utf8(r);std::fprintf(stderr,"%.2400s\n",message.c_str());return jsi::Value::undefined();
    });
    const bool initialized=group=="slides"
        ? _sh_initialize_units(runtime.get(),3,sh_export_site_platform,sh_export_site_slideCharts,creator)
        : _sh_initialize_units(runtime.get(),2,sh_export_site_platform,creator);
    if(!initialized)return 1;
    auto next=rt.global().getPropertyAsFunction(rt,"siteNextTask");
    for(size_t ticks=0;!done&&!failed&&ticks<1000000;ticks++){
        rt.drainMicrotasks();
        if(done||failed||!next.call(rt).getBool())break;
    }
    if(!done&&!failed){
        auto phase=rt.global().getProperty(rt,"sitePhase");
        std::fprintf(stderr,"Conversion finished without a result%s%s\n",phase.isString()?" during ":"",phase.isString()?phase.asString(rt).utf8(rt).c_str():"");
    }
    return done&&!failed?0:1;
}
}
int main(int argc,char **argv) {
    if(argc!=3 || chdir(argv[2])!=0){std::fprintf(stderr,"Conversion job directory required\n");return 2;}
    try{return execute(argv[1]);}
    catch(const std::exception &e){std::fprintf(stderr,"%s\n",e.what());return 1;}
}
