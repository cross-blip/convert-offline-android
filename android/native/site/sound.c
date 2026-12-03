#include <fluidsynth.h>
#include <libopenmpt/libopenmpt.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

static int write_frames(FILE *out,const int16_t *samples,size_t n,uint32_t *len){
    size_t bytes=n*4;
    if(bytes>UINT32_MAX-36-*len||fwrite(samples,1,bytes,out)!=bytes)return 0;
    *len+=(uint32_t)bytes;return 1;
}
static int track(FILE *out,const char *path,int rate,uint32_t *len){
    FILE *in=fopen(path,"rb");if(!in)return 0;
    if(fseek(in,0,SEEK_END)!=0){fclose(in);return 0;}
    long size=ftell(in);
    if(size<0||size>(512L<<20)){fclose(in);return 0;}
    rewind(in);void *data=malloc(size?size:1);
    if(!data||fread(data,1,size,in)!=(size_t)size){free(data);fclose(in);return 0;}
    fclose(in);
    openmpt_module *m=openmpt_module_create_from_memory2(data,size,NULL,NULL,NULL,NULL,NULL,NULL,NULL);
    free(data);if(!m)return 0;
    openmpt_module_set_repeat_count(m,0);
    int16_t samples[4096*2];size_t n;int ok=1;
    while((n=openmpt_module_read_interleaved_stereo(m,rate,4096,samples))>0)
        if(!write_frames(out,samples,n,len)){ok=0;break;}
    openmpt_module_destroy(m);return ok;
}
static int midi(FILE *out,const char *path,int rate,const char *font,uint32_t *len){
    fluid_settings_t *settings=new_fluid_settings();if(!settings)return 0;
    fluid_settings_setnum(settings,"synth.sample-rate",rate);
    fluid_settings_setstr(settings,"player.timing-source","sample");
    fluid_settings_setint(settings,"synth.cpu-cores",1);
    fluid_synth_t *synth=new_fluid_synth(settings);
    fluid_player_t *player=NULL;int ok=0;
    if(!synth||fluid_synth_sfload(synth,font,1)<0)goto done;
    player=new_fluid_player(synth);
    if(!player||fluid_player_add(player,path)!=FLUID_OK||fluid_player_play(player)!=FLUID_OK)goto done;
    int16_t pcm[8192];float left[4096],right[4096];int tail=0;
    while(fluid_player_get_status(player)==FLUID_PLAYER_PLAYING ||
          (fluid_synth_get_active_voice_count(synth)>0 && tail++<100)){
        if(fluid_synth_write_float(synth,4096,left,0,1,right,0,1)!=FLUID_OK)goto done;
        for(int i=0;i<4096;i++){
            float a=left[i]*32767,b=right[i]*32767;
            pcm[2*i]=(int16_t)(a>32767?32767:a< -32768?-32768:a);
            pcm[2*i+1]=(int16_t)(b>32767?32767:b< -32768?-32768:b);
        }
        if(!write_frames(out,pcm,4096,len))goto done;
    }
    ok=1;
done:
    if(player)delete_fluid_player(player);
    if(synth)delete_fluid_synth(synth);
    delete_fluid_settings(settings);return ok;
}
int main(int argc,char **argv){
    if(argc!=5&&argc!=6)return 2;
    int rate=atoi(argv[4]);if(rate<8000||rate>192000)return 2;
    FILE *out=fopen(argv[3],"wb");if(!out)return 1;
    uint8_t h[44]={0};memcpy(h,"RIFF",4);memcpy(h+8,"WAVEfmt ",8);
    h[16]=16;h[20]=1;h[22]=2;memcpy(h+24,&rate,4);uint32_t br=rate*4;
    memcpy(h+28,&br,4);h[32]=4;h[34]=16;memcpy(h+36,"data",4);
    if(fwrite(h,1,44,out)!=44){fclose(out);return 1;}
    uint32_t len=0;
    int ok=argc==6&&strcmp(argv[1],"midi")==0?midi(out,argv[2],rate,argv[5],&len):
           argc==5&&strcmp(argv[1],"tracker")==0?track(out,argv[2],rate,&len):0;
    uint32_t full=len+36;memcpy(h+4,&full,4);memcpy(h+40,&len,4);
    if(!ok||!len||fseek(out,0,SEEK_SET)||fwrite(h,1,44,out)!=44){fclose(out);return 1;}
    return fclose(out)!=0;
}
