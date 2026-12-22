// SPDX-License-Identifier: GPL-2.0-only
#include "libretro.h"
#include <jni.h>
#include <android/native_window_jni.h>
#include <android/log.h>
#include <aaudio/AAudio.h>
#include <EGL/egl.h>
#include <GLES2/gl2.h>
#include <stdlib.h>
#include <stdatomic.h>
#include <string.h>
#include <stdio.h>
#include <time.h>

#define JNI(name) Java_com_izzy2lost_hyper64_Player_##name
static char root[1024], path[1200];
static ANativeWindow *window;
static AAudioStream *audio;
static unsigned width,height;
static enum retro_pixel_format format;
static atomic_bool quit;
static int keys,x,y,gas,brake;
static double fps=60, rate=48000;
static int64_t next;
static bool loaded;
static const struct retro_core_option_v2_definition *defaults;
// Settings from the Java side: internal resolution (passed to the core) and screen filter.
static atomic_int scale10=10, filter;
static atomic_bool optionsChanged;
static char scaleValue[8]="1.0";
// Frames per second over the last second, for the on-screen counter.
static atomic_int fps10;
static int frames;
static int64_t fpsStart;

static void logger(enum retro_log_level level,const char *fmt,...) {
    va_list args;
    va_start(args,fmt);
    __android_log_vprint(ANDROID_LOG_DEBUG+level,"Hyper64",fmt,args);
    va_end(args);
}
static bool environment(unsigned cmd,void *p) {
    switch(cmd) {
    case RETRO_ENVIRONMENT_GET_SYSTEM_DIRECTORY:
    case RETRO_ENVIRONMENT_GET_SAVE_DIRECTORY:
    case RETRO_ENVIRONMENT_GET_CORE_ASSETS_DIRECTORY:
        *(const char **)p=root; return true;
    case RETRO_ENVIRONMENT_GET_LOG_INTERFACE:
        ((struct retro_log_callback*)p)->log=logger; return true;
    case RETRO_ENVIRONMENT_GET_CAN_DUPE:
        *(bool*)p=true; return true;
    case RETRO_ENVIRONMENT_GET_INPUT_BITMASKS: return true;
    case RETRO_ENVIRONMENT_GET_VARIABLE_UPDATE:
        *(bool*)p=atomic_exchange(&optionsChanged,false); return true;
    case RETRO_ENVIRONMENT_GET_FASTFORWARDING:
        *(bool*)p=false; return true;
    case RETRO_ENVIRONMENT_GET_CORE_OPTIONS_VERSION:
        *(unsigned*)p=2; return true;
    case RETRO_ENVIRONMENT_SET_CORE_OPTIONS_V2_INTL:
        defaults=((struct retro_core_options_v2_intl*)p)->us->definitions;
        return true;
    case RETRO_ENVIRONMENT_SET_CORE_OPTIONS_V2:
        defaults=((struct retro_core_options_v2*)p)->definitions;
        return true;
    case RETRO_ENVIRONMENT_GET_VARIABLE: {
        struct retro_variable *var=p;
        var->value=NULL;
        if(!strcmp(var->key,"mame_throttle") || !strcmp(var->key,"mame_buttons_profiles") ||
           !strcmp(var->key,"mame_thread_mode") || !strcmp(var->key,"mame_boot_to_osd"))
            var->value="disabled";
        if(!strcmp(var->key,"mame_hng64_scale")) {
            int v=scale10;
            snprintf(scaleValue,sizeof scaleValue,"%d.%d",v/10,v%10);
            var->value=scaleValue;
        }
        // MAME passes the joystick options directly to its command line.
        for(const struct retro_core_option_v2_definition *o=defaults; !var->value && o && o->key; ++o)
            if(!strcmp(o->key,var->key)) var->value=o->default_value;
        return var->value!=NULL;
    }
    case RETRO_ENVIRONMENT_SET_PIXEL_FORMAT:
        format=*(enum retro_pixel_format*)p;
        return format==RETRO_PIXEL_FORMAT_XRGB8888 || format==RETRO_PIXEL_FORMAT_RGB565;
    case RETRO_ENVIRONMENT_SET_SYSTEM_AV_INFO: {
        struct retro_system_av_info *av=p;
        if(av->timing.fps>1) fps=av->timing.fps;
        if(av->timing.sample_rate>0) rate=av->timing.sample_rate;
        return true;
    }
    case RETRO_ENVIRONMENT_SET_GEOMETRY:
    case RETRO_ENVIRONMENT_SET_INPUT_DESCRIPTORS:
    case RETRO_ENVIRONMENT_SET_VARIABLES: return true;
    case RETRO_ENVIRONMENT_SHUTDOWN: quit=true; return true;
    default: return false;
    }
}
// ---- Video: the frame is drawn with OpenGL ES so the screen filter runs on the GPU.
// Everything here runs on the emulation thread. If EGL is unavailable, frames are copied
// straight into the window instead (no filter).
enum { FILTER_SHARP, FILTER_SMOOTH, FILTER_PIXELS, FILTER_CRT, FILTERS };
static EGLDisplay display=EGL_NO_DISPLAY;
static EGLContext context=EGL_NO_CONTEXT;
static EGLSurface eglSurface=EGL_NO_SURFACE;
static EGLConfig config;
static GLuint programs[FILTERS], texture, quad;
static int texW, texH, texFormat;
static uint32_t *repack;
static size_t repackSize;

static const char *vertexShader=
    "attribute vec2 pos; varying vec2 uv;\n"
    "void main(){ uv=vec2(pos.x*.5+.5,.5-pos.y*.5); gl_Position=vec4(pos,0.,1.); }\n";
// tex: the frame; size: its size in texels; out: the output size in pixels;
// lines: the game's native line count (for CRT scanlines when the frame is upscaled);
// bgr: 1 when the texture holds MAME's XRGB8888 (bytes B,G,R,X).
static const char *fragmentHeader=
    "precision mediump float;\n"
    "varying vec2 uv; uniform sampler2D tex; uniform vec2 size, out_size; uniform float lines, bgr;\n"
    "vec3 fetch(vec2 p){ vec3 c=texture2D(tex,p).rgb; return mix(c,c.bgr,bgr); }\n"
    // sharp bilinear: enlarge by the largest whole factor, then smooth only the remainder
    "vec2 sharp(vec2 p){\n"
    "  vec2 t=p*size, f=fract(t)-.5, k=max(floor(out_size/size),1.);\n"
    "  vec2 r=.5-.5/k; f=(f-clamp(f,-r,r))*k+.5;\n"
    "  return (floor(t)+f)/size; }\n";
static const char *fragmentBodies[FILTERS]={
    "void main(){ gl_FragColor=vec4(fetch(sharp(uv)),1.); }\n",
    "void main(){ gl_FragColor=vec4(fetch(uv),1.); }\n",
    "void main(){ gl_FragColor=vec4(fetch(uv),1.); }\n",
    // CRT: soft scanlines on the game's own lines plus a faint RGB mask on the output pixels
    "void main(){\n"
    "  vec3 c=fetch(sharp(uv));\n"
    "  float d=fract(uv.y*lines)-.5;\n"
    "  float lum=dot(c,vec3(.3,.59,.11));\n"
    "  float beam=mix(.45,.85,lum);\n"
    "  c*=mix(1.,exp(-d*d/(.08*beam)),.65)*1.35;\n"
    "  float m=mod(floor(gl_FragCoord.x),3.);\n"
    "  vec3 mask=m<1.?vec3(1.,.82,.82):m<2.?vec3(.82,1.,.82):vec3(.82,.82,1.);\n"
    "  if(out_size.x>size.x*1.5) c*=mask*1.08;\n"
    "  gl_FragColor=vec4(min(c,1.),1.); }\n",
};

static GLuint shader(GLenum type,const char *a,const char *b) {
    GLuint id=glCreateShader(type);
    const char *src[]={a,b};
    glShaderSource(id,b?2:1,src,NULL);
    glCompileShader(id);
    GLint ok=0; glGetShaderiv(id,GL_COMPILE_STATUS,&ok);
    if(!ok) {
        char log[512]; glGetShaderInfoLog(id,sizeof log,NULL,log);
        __android_log_print(ANDROID_LOG_ERROR,"Hyper64","shader: %s",log);
    }
    return id;
}
static void destroyGl(void) {
    if(display==EGL_NO_DISPLAY) return;
    eglMakeCurrent(display,EGL_NO_SURFACE,EGL_NO_SURFACE,EGL_NO_CONTEXT);
    if(eglSurface!=EGL_NO_SURFACE) eglDestroySurface(display,eglSurface);
    if(context!=EGL_NO_CONTEXT) eglDestroyContext(display,context);
    eglTerminate(display);
    display=EGL_NO_DISPLAY; context=EGL_NO_CONTEXT; eglSurface=EGL_NO_SURFACE;
    memset(programs,0,sizeof programs); texture=quad=0; texW=texH=0;
}
// Creates the context once, and a window surface for each new window.
static bool bindGl(void) {
    if(!window) return false;
    if(display==EGL_NO_DISPLAY) {
        display=eglGetDisplay(EGL_DEFAULT_DISPLAY);
        if(display==EGL_NO_DISPLAY || !eglInitialize(display,NULL,NULL)) { display=EGL_NO_DISPLAY; return false; }
        const EGLint attrs[]={EGL_RENDERABLE_TYPE,EGL_OPENGL_ES2_BIT,EGL_SURFACE_TYPE,EGL_WINDOW_BIT,
            EGL_RED_SIZE,8,EGL_GREEN_SIZE,8,EGL_BLUE_SIZE,8,EGL_NONE};
        EGLint count=0;
        const EGLint ctx[]={EGL_CONTEXT_CLIENT_VERSION,2,EGL_NONE};
        if(!eglChooseConfig(display,attrs,&config,1,&count) || count<1 ||
           (context=eglCreateContext(display,config,EGL_NO_CONTEXT,ctx))==EGL_NO_CONTEXT) {
            destroyGl(); return false;
        }
    }
    if(eglSurface==EGL_NO_SURFACE) {
        eglSurface=eglCreateWindowSurface(display,config,window,NULL);
        if(eglSurface==EGL_NO_SURFACE || !eglMakeCurrent(display,eglSurface,eglSurface,context)) {
            __android_log_print(ANDROID_LOG_WARN,"Hyper64","EGL surface failed: 0x%x",eglGetError());
            destroyGl(); return false;
        }
        eglSwapInterval(display,1);
        if(!programs[0]) {
            GLuint vs=shader(GL_VERTEX_SHADER,vertexShader,NULL);
            for(int i=0;i<FILTERS;i++) {
                GLuint fs=shader(GL_FRAGMENT_SHADER,fragmentHeader,fragmentBodies[i]);
                programs[i]=glCreateProgram();
                glAttachShader(programs[i],vs); glAttachShader(programs[i],fs);
                glBindAttribLocation(programs[i],0,"pos");
                glLinkProgram(programs[i]);
                glDeleteShader(fs);
            }
            glDeleteShader(vs);
            static const float corners[]={-1,-1, 1,-1, -1,1, 1,1};
            glGenBuffers(1,&quad);
            glBindBuffer(GL_ARRAY_BUFFER,quad);
            glBufferData(GL_ARRAY_BUFFER,sizeof corners,corners,GL_STATIC_DRAW);
            glGenTextures(1,&texture);
            glBindTexture(GL_TEXTURE_2D,texture);
            glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_WRAP_S,GL_CLAMP_TO_EDGE);
            glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_WRAP_T,GL_CLAMP_TO_EDGE);
            glPixelStorei(GL_UNPACK_ALIGNMENT,1);
        }
    }
    return true;
}
static void unbindGl(void) {
    if(display==EGL_NO_DISPLAY || eglSurface==EGL_NO_SURFACE) return;
    eglMakeCurrent(display,EGL_NO_SURFACE,EGL_NO_SURFACE,context);
    eglDestroySurface(display,eglSurface);
    eglSurface=EGL_NO_SURFACE;
}
static bool drawGl(const void *data,unsigned w,unsigned h,size_t pitch) {
    if(eglSurface==EGL_NO_SURFACE && !bindGl()) return false;
    const bool rgb565=format==RETRO_PIXEL_FORMAT_RGB565;
    const size_t bpp=rgb565?2:4;
    // GLES 2 cannot skip row padding, so pack the rows tightly when needed.
    if(pitch!=w*bpp) {
        size_t need=(size_t)w*h*bpp;
        if(need>repackSize) { free(repack); repack=malloc(need); repackSize=repack?need:0; }
        if(!repack) return true;
        for(unsigned j=0;j<h;j++) memcpy((uint8_t*)repack+j*w*bpp,(const uint8_t*)data+j*pitch,w*bpp);
        data=repack;
    }
    GLenum fmt=rgb565?GL_RGB:GL_RGBA, type=rgb565?GL_UNSIGNED_SHORT_5_6_5:GL_UNSIGNED_BYTE;
    glBindTexture(GL_TEXTURE_2D,texture);
    if((int)w!=texW || (int)h!=texH || (int)format!=texFormat) {
        glTexImage2D(GL_TEXTURE_2D,0,fmt,w,h,0,fmt,type,data);
        texW=w; texH=h; texFormat=format;
    } else glTexSubImage2D(GL_TEXTURE_2D,0,0,0,w,h,fmt,type,data);
    int f=filter; if(f<0 || f>=FILTERS) f=FILTER_SHARP;
    GLint smooth=f==FILTER_PIXELS?GL_NEAREST:GL_LINEAR;
    glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MIN_FILTER,smooth);
    glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MAG_FILTER,smooth);

    EGLint sw=0, sh=0;
    eglQuerySurface(display,eglSurface,EGL_WIDTH,&sw);
    eglQuerySurface(display,eglSurface,EGL_HEIGHT,&sh);
    glViewport(0,0,sw,sh);
    GLuint prog=programs[f];
    glUseProgram(prog);
    glUniform1i(glGetUniformLocation(prog,"tex"),0);
    glUniform2f(glGetUniformLocation(prog,"size"),(float)w,(float)h);
    glUniform2f(glGetUniformLocation(prog,"out_size"),(float)sw,(float)sh);
    // native frames are 432-448 lines; anything taller is the upscaled frame
    glUniform1f(glGetUniformLocation(prog,"lines"),h>520?(float)h*10/scale10:(float)h);
    glUniform1f(glGetUniformLocation(prog,"bgr"),rgb565?0.f:1.f);
    glBindBuffer(GL_ARRAY_BUFFER,quad);
    glEnableVertexAttribArray(0);
    glVertexAttribPointer(0,2,GL_FLOAT,GL_FALSE,0,0);
    glDrawArrays(GL_TRIANGLE_STRIP,0,4);
    if(!eglSwapBuffers(display,eglSurface)) {
        EGLint err=eglGetError();
        if(err==EGL_BAD_SURFACE || err==EGL_BAD_NATIVE_WINDOW) unbindGl();
        else if(err==EGL_CONTEXT_LOST) destroyGl();
    }
    return true;
}
static void drawCpu(const void *data,unsigned w,unsigned h,size_t pitch) {
    if(w!=width || h!=height) {
        if(ANativeWindow_setBuffersGeometry(window,w,h,WINDOW_FORMAT_RGBX_8888)) return;
        width=w; height=h;
    }
    ANativeWindow_Buffer b;
    if(ANativeWindow_lock(window,&b,NULL)) return;
    if(b.width==(int)w && b.height==(int)h && (b.format==WINDOW_FORMAT_RGBX_8888 || b.format==WINDOW_FORMAT_RGBA_8888)) {
        for(unsigned j=0;j<h;j++) {
            const uint8_t *row=(const uint8_t*)data+j*pitch;
            uint32_t *dst=(uint32_t*)b.bits+j*b.stride;
            for(unsigned i=0;i<w;i++) {
                if(format==RETRO_PIXEL_FORMAT_XRGB8888) {
                    uint32_t c=((const uint32_t*)row)[i];
                    dst[i]=0xff000000 | ((c&255)<<16) | (c&0xff00) | ((c>>16)&255);
                } else {
                    uint16_t c=((const uint16_t*)row)[i];
                    dst[i]=0xff000000 | ((c&31)<<19) | ((c&2016)<<5) | (c>>8 & 248);
                }
            }
        }
    }
    ANativeWindow_unlockAndPost(window);
}
static bool cpuOnly;
static void video(const void *data,unsigned w,unsigned h,size_t pitch) {
    if(!data || !window || !w || !h) return;
    frames++;
    if(!cpuOnly && drawGl(data,w,h,pitch)) return;
    if(!cpuOnly) {
        __android_log_print(ANDROID_LOG_WARN,"Hyper64","OpenGL ES unavailable; drawing without filters");
        cpuOnly=true;
    }
    drawCpu(data,w,h,pitch);
}
static void closeAudio(void) {
    if(audio) AAudioStream_close(audio);
    audio=NULL;
}
static void openAudio(void) {
    AAudioStreamBuilder *builder=NULL;
    if(AAudio_createStreamBuilder(&builder)!=AAUDIO_OK) return;
    AAudioStreamBuilder_setSampleRate(builder,(int)rate);
    AAudioStreamBuilder_setChannelCount(builder,2);
    AAudioStreamBuilder_setFormat(builder,AAUDIO_FORMAT_PCM_I16);
    if(AAudioStreamBuilder_openStream(builder,&audio)==AAUDIO_OK &&
       AAudioStream_requestStart(audio)!=AAUDIO_OK) closeAudio();
    AAudioStreamBuilder_delete(builder);
}
static size_t batch(const int16_t *samples,size_t frames) {
    if(audio && AAudioStream_write(audio,samples,frames,20000000)<0) {
        closeAudio(); openAudio();
    }
    return frames;
}
static void sample(int16_t l,int16_t r) { int16_t s[]={l,r}; batch(s,1); }
static void pollInput(void) {}
static int16_t input(unsigned port,unsigned device,unsigned index,unsigned id) {
    if(port) return 0;
    if(device==RETRO_DEVICE_JOYPAD)
        return id==RETRO_DEVICE_ID_JOYPAD_MASK ? keys : id<16 ? (keys>>id)&1 : 0;
    if(device==RETRO_DEVICE_ANALOG && index==RETRO_DEVICE_INDEX_ANALOG_LEFT) return id?y:x;
    if(device==RETRO_DEVICE_ANALOG && index==RETRO_DEVICE_INDEX_ANALOG_BUTTON)
        return id==RETRO_DEVICE_ID_JOYPAD_R2 ? gas : id==RETRO_DEVICE_ID_JOYPAD_L2 ? brake : 0;
    return 0;
}
JNIEXPORT void JNICALL JNI(surface)(JNIEnv *env,jclass cls,jobject s) {
    unbindGl();
    if(window) ANativeWindow_release(window);
    window=s?ANativeWindow_fromSurface(env,s):NULL;
    width=height=0; next=0;
}
// scale: internal resolution in tenths (10 = native, 15 = 1.5x ...); f: screen filter.
JNIEXPORT void JNICALL JNI(options)(JNIEnv *env,jclass cls,jint scale,jint f) {
    if(scale<10 || scale>40) scale=10;
    if(atomic_exchange(&scale10,scale)!=scale) optionsChanged=true;
    filter=f;
}
JNIEXPORT jfloat JNICALL JNI(fps)(JNIEnv *env,jclass cls) { return fps10/10.f; }
JNIEXPORT jboolean JNICALL JNI(start)(JNIEnv *env,jclass cls,jstring dir,jstring id) {
    const char *d=(*env)->GetStringUTFChars(env,dir,NULL), *g=(*env)->GetStringUTFChars(env,id,NULL);
    snprintf(root,sizeof root,"%s",d);
    snprintf(path,sizeof path,"%s/%s.zip",root,g);
    (*env)->ReleaseStringUTFChars(env,dir,d);
    (*env)->ReleaseStringUTFChars(env,id,g);
    retro_set_environment(environment);
    retro_set_video_refresh(video);
    retro_set_audio_sample(sample);
    retro_set_audio_sample_batch(batch);
    retro_set_input_poll(pollInput);
    retro_set_input_state(input);
    retro_init();
    struct retro_game_info game={.path=path};
    loaded=retro_load_game(&game);
    if(loaded) {
        struct retro_system_av_info av={0};
        retro_get_system_av_info(&av);
        environment(RETRO_ENVIRONMENT_SET_SYSTEM_AV_INFO,&av);
        openAudio();
    }
    return loaded;
}
static int64_t nanos(void) {
    struct timespec t;
    clock_gettime(CLOCK_MONOTONIC,&t);
    return (int64_t)t.tv_sec*1000000000+t.tv_nsec;
}
JNIEXPORT jboolean JNICALL JNI(frame)(JNIEnv *env,jclass cls,jint k,jint a,jint b,jint r,jint l) {
    keys=k; x=a; y=b; gas=r; brake=l;
    retro_run();
    int64_t now=nanos();
    if(now-fpsStart>=1000000000) {
        if(fpsStart) fps10=(int)(frames*1e10/(now-fpsStart)+.5);
        fpsStart=now; frames=0;
    }
    if(now-next>50000000) next=now;
    next+=(int64_t)(1e9/fps);
    if(next>now) {
        struct timespec delay={0,next-now};
        nanosleep(&delay,NULL);
    }
    return !quit;
}
JNIEXPORT void JNICALL JNI(stop)(JNIEnv *env,jclass cls) {
    closeAudio();
    if(loaded) retro_unload_game();
    retro_deinit();
    JNI(surface)(env,cls,NULL);
    destroyGl();
}
