#include <assimp/DefaultIOSystem.h>
#include <assimp/Exporter.hpp>
#include <assimp/Importer.hpp>
#include <assimp/material.h>
#include <assimp/postprocess.h>
#include <assimp/scene.h>
#include <algorithm>
#include <array>
#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <fstream>
#include <limits.h>
#include <stdexcept>
#include <string>
#include <vector>

// The only external resource a model reader may open is the staged input itself.
class InputFile final : public Assimp::DefaultIOSystem {
    std::string input;
public:
    explicit InputFile(const char *path) : input(path) {}
    bool Exists(const char *path) const override {
        char resolved[PATH_MAX];
        return realpath(path, resolved) && input == resolved;
    }
    Assimp::IOStream *Open(const char *path, const char *mode) override {
        return mode[0] == 'r' && Exists(path) ? DefaultIOSystem::Open(path, mode) : nullptr;
    }
};

struct ScreenPoint { float x, y, z; };
static float edge(ScreenPoint a, ScreenPoint b, float x, float y) {
    return (x-a.x)*(b.y-a.y) - (y-a.y)*(b.x-a.x);
}

static void preview(const aiScene &scene, const char *output, int width, int height) {
    if (width < 1 || height < 1 || width > 8192 || height > 8192 ||
            static_cast<int64_t>(width)*height > 16000000) throw std::runtime_error("Preview dimensions too large");
    aiVector3D lo(INFINITY), hi(-INFINITY);
    for (unsigned m=0; m<scene.mNumMeshes; m++) {
        const aiMesh &mesh = *scene.mMeshes[m];
        for (unsigned i=0; i<mesh.mNumVertices; i++) {
            const auto &v = mesh.mVertices[i];
            if (!std::isfinite(v.x) || !std::isfinite(v.y) || !std::isfinite(v.z)) throw std::runtime_error("Invalid coordinates");
            for (int axis=0; axis<3; axis++) {
                lo[axis] = std::min(lo[axis],v[axis]); hi[axis] = std::max(hi[axis],v[axis]);
            }
        }
    }
    const auto center = (lo+hi)*0.5f;
    const float radius = std::max((hi-lo).Length()*0.5f, 1e-8f);
    const auto back = aiVector3D(1,0.8f,1.5f).Normalize();
    const auto right = (aiVector3D(0,1,0)^back).Normalize();
    const auto up = back^right;
    const float focus = height/(2*std::tan(0.39269908f));
    const float distance = radius/std::sin(std::atan(std::min(width,height)/(2*focus)));
    using RGB = std::array<unsigned char,3>;
    std::vector<RGB> pixels(width*height,RGB{66,66,66});
    std::vector<float> depth(width*height,0);
    auto draw = [&](int x,int y,float z,RGB color) {
        if (x<0 || x>=width || y<0 || y>=height) return;
        int index=y*width+x;
        if (z>depth[index]) { depth[index]=z; pixels[index]=color; }
    };
    for (unsigned m=0; m<scene.mNumMeshes; m++) {
        const auto &mesh = *scene.mMeshes[m];
        std::vector<ScreenPoint> points(mesh.mNumVertices);
        for (unsigned i=0; i<mesh.mNumVertices; i++) {
            auto v=mesh.mVertices[i]-center;
            float inv=1/(distance-v*back);
            points[i]={width*0.5f+focus*(v*right)*inv,height*0.5f-focus*(v*up)*inv,inv};
        }
        aiColor3D base(0.72f,0.72f,0.72f);
        scene.mMaterials[mesh.mMaterialIndex]->Get(AI_MATKEY_COLOR_DIFFUSE,base);
        for (unsigned f=0; f<mesh.mNumFaces; f++) {
            const auto &face=mesh.mFaces[f];
            if (face.mNumIndices==1) {
                auto p=points[face.mIndices[0]];
                draw(std::lround(p.x),std::lround(p.y),p.z,RGB{210,210,210});
                continue;
            }
            if (face.mNumIndices!=3) continue;
            auto i=face.mIndices[0], j=face.mIndices[1], k=face.mIndices[2];
            auto a=points[i], b=points[j], c=points[k];
            auto normal=((mesh.mVertices[j]-mesh.mVertices[i])^(mesh.mVertices[k]-mesh.mVertices[i])).NormalizeSafe();
            const float light=0.42f+0.58f*std::abs(normal*back);
            aiColor3D color=base;
            if (mesh.HasVertexColors(0)) {
                auto rgb=(mesh.mColors[0][i]+mesh.mColors[0][j]+mesh.mColors[0][k]) / 3.0f;
                color=aiColor3D(rgb.r,rgb.g,rgb.b);
            }
            RGB shade;
            for (int ch=0; ch<3; ch++) shade[ch]=static_cast<unsigned char>(std::clamp(color[ch]*light,0.0f,1.0f)*255);
            float area=edge(a,b,c.x,c.y);
            if (std::abs(area)<1e-7f) continue;
            int xmax=std::min(width-1,(int)std::ceil(std::max({a.x,b.x,c.x})));
            int ymax=std::min(height-1,(int)std::ceil(std::max({a.y,b.y,c.y})));
            for (int y=std::max(0,(int)std::floor(std::min({a.y,b.y,c.y}))); y<=ymax; y++) {
                for (int x=std::max(0,(int)std::floor(std::min({a.x,b.x,c.x}))); x<=xmax; x++) {
                    float u=edge(b,c,x+0.5f,y+0.5f)/area, v=edge(c,a,x+0.5f,y+0.5f)/area, w=1-u-v;
                    if (u>=0 && v>=0 && w>=0) draw(x,y,u*a.z+v*b.z+w*c.z,shade);
                }
            }
        }
    }
    std::ofstream ppm(output,std::ios::binary);
    ppm<<"P6\n"<<width<<" "<<height<<"\n255\n";
    ppm.write(reinterpret_cast<const char *>(pixels.data()),pixels.size()*3);
    ppm.close();
    if (!ppm) throw std::runtime_error("Cannot write preview");
}

int main(int argc,char **argv) {
    try {
        if (argc!=4 && argc!=6) throw std::runtime_error("Expected input, output and format");
        const bool render=std::string(argv[3])=="preview";
        Assimp::Importer importer;
        char input[PATH_MAX];
        if (!realpath(argv[1],input)) throw std::runtime_error("Missing input");
        importer.SetIOHandler(new InputFile(input));
        const unsigned flags=aiProcess_Triangulate | aiProcess_ValidateDataStructure |
            (render ? aiProcess_PreTransformVertices : 0u);
        const aiScene *scene=importer.ReadFile(input,flags);
        if (!scene) throw std::runtime_error(importer.GetErrorString());
        if (!scene->HasMeshes()) throw std::runtime_error("No meshes found");
        if (render) {
            if (argc!=6) throw std::runtime_error("Missing preview dimensions");
            preview(*scene,argv[2],std::stoi(argv[4]),std::stoi(argv[5]));
        } else {
            Assimp::Exporter exporter;
            if (exporter.Export(scene,argv[3],argv[2])!=AI_SUCCESS) throw std::runtime_error(exporter.GetErrorString());
        }
        return 0;
    } catch (const std::exception &error) {
        std::fprintf(stderr,"%s\n",error.what());
        return 1;
    }
}
