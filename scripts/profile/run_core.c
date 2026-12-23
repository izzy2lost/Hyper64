// SPDX-License-Identifier: GPL-2.0-only
// Runs the MAME core without a display, as fast as it can. See README.md in this folder.
//   run_core <core.so> <rom folder> <game> <frames> <scale> [report every n frames] [screenshot every n]
// Environment: PLAY scripted input, THREAD worker threads, ASYNC background frames, NOHASH copy
// frames instead of hashing them, HASH=file frame hashes, AUD=file raw audio, SHOT=n one
// screenshot, SLOW=ms list frames slower than this, EXIT normal exit (writes the profile), V verbose log.
#include "libretro.h"
#include <dlfcn.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>
#include <stdint.h>
#include <stdarg.h>
#include <unistd.h>
static char root[512]; static const char *scale; static int fr; static uint64_t hash=1469598103934665603ull, ahash=1469598103934665603ull;
static const struct retro_core_option_v2_definition *defs; static int ppm; static int verbose; static FILE*hf;
static double now(){struct timespec t;clock_gettime(CLOCK_MONOTONIC,&t);return t.tv_sec+t.tv_nsec*1e-9;}
static double cpu(){struct timespec t;clock_gettime(CLOCK_THREAD_CPUTIME_ID,&t);return t.tv_sec+t.tv_nsec*1e-9;}
static double pcpu(){struct timespec t;clock_gettime(CLOCK_PROCESS_CPUTIME_ID,&t);return t.tv_sec+t.tv_nsec*1e-9;}
static void lg(enum retro_log_level l,const char*f,...){if(l<RETRO_LOG_WARN&&!verbose)return;va_list a;va_start(a,f);vfprintf(stderr,f,a);va_end(a);}
static bool env(unsigned c,void*p){switch(c){
 case RETRO_ENVIRONMENT_GET_SYSTEM_DIRECTORY:case RETRO_ENVIRONMENT_GET_SAVE_DIRECTORY:case RETRO_ENVIRONMENT_GET_CORE_ASSETS_DIRECTORY:*(const char**)p=root;return true;
 case RETRO_ENVIRONMENT_GET_LOG_INTERFACE:((struct retro_log_callback*)p)->log=lg;return true;
 case RETRO_ENVIRONMENT_GET_CAN_DUPE:*(bool*)p=true;return true;
 case RETRO_ENVIRONMENT_GET_INPUT_BITMASKS:return true;
 case RETRO_ENVIRONMENT_GET_VARIABLE_UPDATE:*(bool*)p=false;return true;
 case RETRO_ENVIRONMENT_GET_FASTFORWARDING:*(bool*)p=false;return true;
 case RETRO_ENVIRONMENT_GET_CORE_OPTIONS_VERSION:*(unsigned*)p=2;return true;
 case RETRO_ENVIRONMENT_SET_CORE_OPTIONS_V2_INTL:defs=((struct retro_core_options_v2_intl*)p)->us->definitions;return true;
 case RETRO_ENVIRONMENT_SET_CORE_OPTIONS_V2:defs=((struct retro_core_options_v2*)p)->definitions;return true;
 case RETRO_ENVIRONMENT_GET_VARIABLE:{struct retro_variable*v=p;v->value=NULL;
  if(!strcmp(v->key,"mame_throttle")||!strcmp(v->key,"mame_buttons_profiles")||!strcmp(v->key,"mame_boot_to_osd"))v->value="disabled";
  if(!strcmp(v->key,"mame_thread_mode"))v->value=getenv("THREAD")?"enabled":"disabled";
  if(!strcmp(v->key,"mame_hng64_scale"))v->value=scale;
  for(const struct retro_core_option_v2_definition*o=defs;!v->value&&o&&o->key;++o)if(!strcmp(o->key,v->key))v->value=o->default_value;
  return v->value!=NULL;}
 case RETRO_ENVIRONMENT_SET_PIXEL_FORMAT:return *(int*)p==RETRO_PIXEL_FORMAT_XRGB8888;
 case RETRO_ENVIRONMENT_SET_SYSTEM_AV_INFO:case RETRO_ENVIRONMENT_SET_GEOMETRY:case RETRO_ENVIRONMENT_SET_INPUT_DESCRIPTORS:case RETRO_ENVIRONMENT_SET_VARIABLES:return true;
 default:return false;}}
static double hashT; static const char*tag;static int fr_cb;
static void video(const void*d,unsigned w,unsigned h,size_t pitch){double t=now();uint64_t k=1469598103934665603ull;
 if(d){for(unsigned y=0;y<h;y++){const uint32_t*r=(const uint32_t*)((const char*)d+y*pitch);for(unsigned x=0;x<w;x++){k=(k^(r[x]&0xffffff))*1099511628211ull;}}
 if((ppm&&fr%ppm==0)||(getenv("SHOT")&&atoi(getenv("SHOT"))==fr)){char n[256];snprintf(n,256,"%s_%05d.ppm",tag,fr);FILE*f=fopen(n,"wb");fprintf(f,"P6 %u %u 255\n",w,h);for(unsigned y=0;y<h;y++){const uint8_t*r=(const uint8_t*)d+y*pitch;for(unsigned x=0;x<w;x++){fputc(r[x*4+2],f);fputc(r[x*4+1],f);fputc(r[x*4],f);}}fclose(f);}}
 hash=(hash^k)*1099511628211ull; if(hf)fprintf(hf,"%d %016llx %ux%u\n",fr_cb?fr_cb:fr,(unsigned long long)k,w,h); if(hf&&fr%50==0)fflush(hf); hashT+=now()-t;}
static int cbn;static uint32_t copybuf[3072*3072];static int nohash,async;
static void video0(const void*d,unsigned w,unsigned h,size_t p){double t=now();if(d&&nohash)for(unsigned y=0;y<h;y++)memcpy(copybuf+y*w,(const char*)d+y*p,w*4);else if(!async)video(d,w,h,p);if(nohash)hashT+=now()-t;}
static void framecb(const void*d,unsigned w,unsigned h,size_t p){cbn++;if(nohash){for(unsigned y=0;y<h;y++)memcpy(copybuf+y*w,(const char*)d+y*p,w*4);return;}int k=fr;(void)k;double q=hashT;fr_cb=cbn;video(d,w,h,p);hashT=q;}
static FILE*af;static size_t batch(const int16_t*s,size_t n){if(getenv("AUD")&&!af)af=fopen(getenv("AUD"),"wb");if(af)fwrite(s,4,n,af);for(size_t i=0;i<n*2;i++)ahash=(ahash^(uint16_t)s[i])*1099511628211ull;return n;}
static void smp(int16_t l,int16_t r){int16_t s[]={l,r};batch(s,1);}
static void poll(){}
// coin at 1200, start presses, then hold A (fighters) / gas (drive) with periodic presses
static int keys(){int k=0; if(getenv("PLAY")){ if((fr>=1200&&fr<1212)||(fr>=1240&&fr<1252))k|=1<<RETRO_DEVICE_ID_JOYPAD_SELECT; if(fr>1300&&fr%120<8)k|=1<<RETRO_DEVICE_ID_JOYPAD_START; if(fr>1400&&fr%40<6)k|=1<<RETRO_DEVICE_ID_JOYPAD_B; if(fr>1400&&fr%60>50)k|=1<<RETRO_DEVICE_ID_JOYPAD_A; if(fr>1700&&fr%100<90)k|=1<<RETRO_DEVICE_ID_JOYPAD_R2; } return k;}
static int16_t input(unsigned p,unsigned d,unsigned i,unsigned id){if(p)return 0;int k=keys();if(d==RETRO_DEVICE_JOYPAD)return id==RETRO_DEVICE_ID_JOYPAD_MASK?k:id<16?(k>>id)&1:0;if(d==RETRO_DEVICE_ANALOG&&i==RETRO_DEVICE_INDEX_ANALOG_BUTTON&&id==RETRO_DEVICE_ID_JOYPAD_R2)return (k>>id&1)*32767;return 0;}
#define S(n) __typeof__(n)*n##_=dlsym(h,#n)
int main(int c,char**v){void*h=dlopen(v[1],RTLD_NOW);if(!h){puts(dlerror());return 1;}
 S(retro_set_environment);S(retro_set_video_refresh);S(retro_set_audio_sample);S(retro_set_audio_sample_batch);S(retro_set_input_poll);S(retro_set_input_state);S(retro_init);S(retro_load_game);S(retro_run);
 snprintf(root,512,"%s",v[2]);tag=v[3];int n=atoi(v[4]);scale=v[5];int step=c>6?atoi(v[6]):300;ppm=c>7?atoi(v[7]):0;verbose=getenv("V")!=NULL; if(getenv("HASH"))hf=fopen(getenv("HASH"),"w");
 char path[800];snprintf(path,800,"%s/%s.zip",root,v[3]);
 retro_set_environment_(env);retro_set_video_refresh_(video0);retro_set_audio_sample_(smp);retro_set_audio_sample_batch_(batch);retro_set_input_poll_(poll);retro_set_input_state_(input);
 nohash=getenv("NOHASH")!=NULL;async=getenv("ASYNC")!=NULL;if(async){void(*f)(void*)=dlsym(h,"retro_hng64_set_frame_callback");f(framecb);}retro_init_();struct retro_game_info g={.path=path};if(!retro_load_game_(&g)){puts("load failed");return 1;}
 double a=now(),ca=cpu(),pa=pcpu(),A=a;hashT=0;double tot=0;
 double slow=getenv("SLOW")?atof(getenv("SLOW")):0;int pat=getenv("PROFAT")?atoi(getenv("PROFAT")):0;for(fr=1;fr<=n;fr++){if(pat&&fr==pat){char q[300];snprintf(q,300,"./simpleperf record -e cpu-cycles:u -f 1500 --call-graph fp --duration 6 -o %s -p %d >/dev/null 2>&1 &",getenv("PROF"),getpid());system(q);}double rb=now(),hb=hashT;retro_run_();double took=(now()-rb-(hashT-hb))*1000;if(slow&&fr>60&&took>slow)printf("slow frame %d: %.1f ms\n",fr,took);if(fr%step==0){double b=now(),cb=cpu(),pb=pcpu();double e=b-a-hashT;printf("%s f%5d  %6.1f fps  main %5.1f ms  allcpu %5.1f ms\n",v[3],fr,step/e,(cb-ca-hashT)*1000/step,(pb-pa-hashT)*1000/step);fflush(stdout);tot+=e;a=now();ca=cpu();pa=pcpu();hashT=0;}}
 printf("%s TOTAL %.1f fps video %016llx audio %016llx\n",v[3],n/tot,(unsigned long long)hash,(unsigned long long)ahash);fflush(stdout);if(async)usleep(300000);if(af)fflush(af);if(hf)fflush(hf);if(getenv("EXIT"))exit(0);_exit(0);}
