/* Render the converter's Three.js scenes into the native raster surface. */
const clamp=(v,a,b)=>Math.max(a,Math.min(b,v));
const srgb=value=>value<=0.0031308?12.92*value:1.055*Math.pow(value,1/2.4)-0.055;
const linear=value=>value<=0.04045?value/12.92:Math.pow((value+0.055)/1.055,2.4);

function lighting(scene){
    const lights=[];
    scene.traverseVisible(light=>{
        if(!light.isAmbientLight&&!light.isHemisphereLight&&!light.isDirectionalLight)return;
        const direction=light.getWorldPosition(light.position.clone());
        if(light.isDirectionalLight){
            light.target.updateWorldMatrix(true,false);
            direction.sub(light.target.getWorldPosition(light.position.clone()));
        }
        direction.normalize();
        lights.push({light,direction});
    });
    return lights;
}

function shadedColor(material,normal,vertexColor,base,lights){
    const channels=["r","g","b"];
    const intensity=[0,0,0];
    for(const {light,direction} of lights){
        const facing=normal.dot(direction);
        for(let k=0;k<3;k++){
            const channel=channels[k];
            let energy=light.color[channel];
            if(light.isDirectionalLight)energy*=Math.max(0,facing);
            if(light.isHemisphereLight){
                const ground=light.groundColor[channel];
                energy=ground+(energy-ground)*clamp((facing+1)/2,0,1);
            }
            intensity[k]+=energy*light.intensity;
        }
    }
    return base.map((value,k)=>{
        const albedo=material.color?material.color[channels[k]]:linear(value/255);
        const emission=material.emissive?material.emissive[channels[k]]*(material.emissiveIntensity??1):0;
        return 255*srgb(clamp(albedo*vertexColor[k]*intensity[k]/Math.PI+emission,0,1));
    });
}
function clip(vertices,axis,sign){
    if(!vertices.length)return vertices;
    const result=[];
    let a=vertices[vertices.length-1],da=a[3]+sign*a[axis];
    for(const b of vertices){
        const db=b[3]+sign*b[axis];
        if((da>=0)!==(db>=0)){
            const t=da/(da-db);result.push(a.map((value,i)=>value+(b[i]-value)*t));
        }
        if(db>=0)result.push(b);
        a=b;da=db;
    }
    return result;
}
function textureOf(mat){
    const map=mat.map,im=map && map.image;
    if(!im)return null;
    const data=im.bitmap?im.bitmap.data:im.data;
    if(!data||data.length<im.width*im.height*4)return null;
    return {data,w:im.width,h:im.height,flip:map.flipY};
}
function drawTriangle(a,b,c,state){
    const {w,h,depth,pixels,texture,opacity}=state;
    function project(p){
        const inv=1/p[3];return [(p[0]*inv+1)*w/2,(1-p[1]*inv)*h/2,p[2]*inv,inv,...p.slice(4).map(v=>v*inv)];
    }
    a=project(a);b=project(b);c=project(c);
    const area=(b[1]-c[1])*(a[0]-c[0])+(c[0]-b[0])*(a[1]-c[1]);
    if(Math.abs(area)<1e-8)return;
    const left=clamp(Math.floor(Math.min(a[0],b[0],c[0])),0,w-1),right=clamp(Math.ceil(Math.max(a[0],b[0],c[0])),0,w-1);
    const top=clamp(Math.floor(Math.min(a[1],b[1],c[1])),0,h-1),bottom=clamp(Math.ceil(Math.max(a[1],b[1],c[1])),0,h-1);
    for(let y=top;y<=bottom;y++)for(let x=left;x<=right;x++){
        const p=((b[1]-c[1])*(x+.5-c[0])+(c[0]-b[0])*(y+.5-c[1]))/area;
        const q=((c[1]-a[1])*(x+.5-c[0])+(a[0]-c[0])*(y+.5-c[1]))/area,r=1-p-q;
        if(p<0||q<0||r<0)continue;
        const idx=y*w+x,z=p*a[2]+q*b[2]+r*c[2];
        if(z>=depth[idx])continue;
        const recip=1/(p*a[3]+q*b[3]+r*c[3]),offset=idx*4;
        let tex=0,alpha=opacity;
        if(texture){
            const u=(p*a[4]+q*b[4]+r*c[4])*recip,v=(p*a[5]+q*b[5]+r*c[5])*recip;
            const region=(coord,n)=>clamp(Math.floor((coord-Math.floor(coord))*n),0,n-1);
            tex=4*(region(texture.flip?1-v:v,texture.h)*texture.w+region(u,texture.w));alpha*=texture.data[tex+3]/255;
        }
        if(alpha<=0.001)continue;
        for(let k=0;k<3;k++){
            const color=clamp((p*a[k+6]+q*b[k+6]+r*c[k+6])*recip,0,255)*(texture?texture.data[tex+k]/255:1);
            pixels[offset+k]=Math.round(color*alpha+pixels[offset+k]*(1-alpha));
        }
        pixels[offset+3]=Math.round(255*alpha+pixels[offset+3]*(1-alpha));
        if(alpha>=.99)depth[idx]=z;
    }
}
class Renderer{
    constructor({canvas}){this.domElement=canvas;}
    setSize(w,h){if(this.domElement.width!==w)this.domElement.width=w;if(this.domElement.height!==h)this.domElement.height=h;}
    dispose(){}
    render(scene,camera){
        const canvas=this.domElement,w=canvas.width,h=canvas.height,pixels=canvas.bitmap.data;
        const clear=scene.background && scene.background.isColor?scene.background.getHex():0;
        for(let i=0;i<pixels.length;i+=4){pixels[i]=clear>>16;pixels[i+1]=(clear>>8)&255;pixels[i+2]=clear&255;pixels[i+3]=255;}
        const depth=new Float32Array(w*h);depth.fill(Infinity);
        scene.updateMatrixWorld(true);camera.updateMatrixWorld(true);
        const view=camera.projectionMatrix.clone().multiply(camera.matrixWorldInverse);
        const lights=lighting(scene);
        scene.traverseVisible(obj=>{
            if(!obj.isMesh&&!obj.isPoints&&!obj.isLine)return;
            const geo=obj.geometry,position=geo.attributes.position;
            if(!position)return;
            const m=view.clone().multiply(obj.matrixWorld).elements;
            const index=geo.index,all=index?index.count:position.count;
            const uv=geo.attributes.uv,colors=geo.attributes.color,normals=geo.attributes.normal;
            const normalMatrix=normals?obj.normalMatrix.clone().getNormalMatrix(obj.matrixWorld):null;
            const groups=Array.isArray(obj.material)?geo.groups:[{start:0,count:all,materialIndex:0}];
            for(const group of groups){
                const mat=Array.isArray(obj.material)?obj.material[group.materialIndex]:obj.material;
                if(!mat||mat.visible===false)continue;
                const color=mat.color?mat.color.getHex():0xffffff,base=[color>>16,(color>>8)&255,color&255];
                const vertices=new Map(),local=obj.position.clone(),normal=obj.position.clone();
                const lit=obj.isMesh && normalMatrix && lights.length && !mat.isMeshBasicMaterial && !mat.isShaderMaterial &&
                    (mat.isMeshLambertMaterial || mat.isMeshPhongMaterial || mat.isMeshStandardMaterial || mat.isMeshPhysicalMaterial);
                function vertex(idx){
                    if(vertices.has(idx))return vertices.get(idx);
                    if(obj.getVertexPosition)obj.getVertexPosition(idx,local);else local.fromBufferAttribute(position,idx);
                    const {x,y,z}=local;
                    const p=[0,1,2,3].map(k=>m[k]*x+m[4+k]*y+m[8+k]*z+m[12+k]);
                    const vertexColor=mat.vertexColors&&colors?[colors.getX(idx),colors.getY(idx),colors.getZ(idx)]:[1,1,1];
                    if(lit)normal.fromBufferAttribute(normals,idx).applyNormalMatrix(normalMatrix);
                    const shaded=lit?shadedColor(mat,normal,vertexColor,base,lights):base.map((value,k)=>value*vertexColor[k]);
                    p.push(uv?uv.getX(idx):0,uv?uv.getY(idx):0,...shaded);
                    vertices.set(idx,p);return p;
                }
                const state={w,h,depth,pixels,texture:textureOf(mat),opacity:mat.opacity===undefined?1:mat.opacity};
                const stride=obj.isPoints?1:obj.isLineSegments?2:obj.isLine?1:3;
                const start=Math.max(group.start,geo.drawRange.start),end=Math.min(all,group.start+group.count,geo.drawRange.start+geo.drawRange.count);
                for(let i=start;i+(obj.isPoints?0:obj.isLine?1:2)<end;i+=stride){
                    const at=j=>vertex(index?index.getX(j):j);
                    const a=at(i);
                    if(obj.isPoints||obj.isLine){
                        const b=obj.isLine?at(i+1):a;
                        if(a[3]<=0||b[3]<=0)continue;
                        const sx=(a[0]/a[3]+1)*w/2,sy=(1-a[1]/a[3])*h/2,ex=(b[0]/b[3]+1)*w/2,ey=(1-b[1]/b[3])*h/2;
                        const steps=Math.max(1,Math.min(w+h,Math.ceil(Math.max(Math.abs(ex-sx),Math.abs(ey-sy)))));
                        for(let j=0;j<=steps;j++){
                            const t=j/steps,x=Math.round(sx+(ex-sx)*t),y=Math.round(sy+(ey-sy)*t),z=(1-t)*a[2]/a[3]+t*b[2]/b[3];
                            if(x<0||y<0||x>=w||y>=h||z<-1||z>1||depth[y*w+x]<=z)continue;
                            const n=y*w+x;depth[n]=z;for(let k=0;k<3;k++)pixels[n*4+k]=a[6+k];
                        }
                        continue;
                    }
                    let polygon=[a,at(i+1),at(i+2)];
                    for(let axis=0;axis<3&&polygon.length;axis++){polygon=clip(polygon,axis,1);polygon=clip(polygon,axis,-1);}
                    for(let t=1;t+1<polygon.length;t++)drawTriangle(polygon[0],polygon[t],polygon[t+1],state);
                }
            }
        });
    }
}
exports.Renderer=Renderer;
