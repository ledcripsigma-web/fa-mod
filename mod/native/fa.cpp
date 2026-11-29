// fa mod core: esp boxes + aim assist via il2cpp runtime api, no hardcoded offsets
#include <jni.h>
#include <dlfcn.h>
#include <pthread.h>
#include <cmath>
#include <cstring>
#include <cstdint>
#include <cstdlib>
#include <unistd.h>

typedef void* (*fnptr)();
struct Arr { void* k; void* mon; void* bounds; uintptr_t len; void* vector[]; };

static void* (*dom_get)();
static void* (*dom_asms)(void*);
static void* (*asm_img)(void*);
static int (*img_count)(void*);
static void* (*img_cls)(void*, int);
static const char* (*img_name)(void*);
static void* (*cls_by_name)(void*, const char*, const char*);
static void* (*cls_method)(void*, const char*, int);
static void* (*rt_invoke)(void* m, void* o, void** args, void** exc);
static void* (*cls_get_type)(void*);
static void* (*type_obj)(void*);
static void* (*val_box)(void*, void*);
static void* (*obj_unbox)(void*);
static void* (*thr_attach)(void*);

#define SYM(h,n) if(!(*(void**)&n=dlsym(h,#n))) return nullptr
static void* il2cpp_syms(){
    void* h = dlopen("libil2cpp.so", RTLD_NOW);
    if(!h) h = dlopen(nullptr, RTLD_NOW);
    if(!h) return nullptr;
    SYM(h, dom_get); SYM(h, dom_asms); SYM(h, asm_img); SYM(h, img_count);
    SYM(h, img_cls); SYM(h, img_name); SYM(h, cls_by_name); SYM(h, cls_method);
    SYM(h, rt_invoke); SYM(h, cls_get_type); SYM(h, type_obj); SYM(h, val_box);
    SYM(h, obj_unbox); SYM(h, thr_attach);
    return h;
}

static void* find_image(const char* want){
    void* d = dom_get(); if(!d) return nullptr;
    Arr* a = (Arr*)dom_asms(d); if(!a) return nullptr;
    for(uintptr_t i=0;i<a->len;i++){
        void* img = asm_img(((void**)a->vector)[i]);
        if(img){
            const char* n = img_name(img);
            if(n){
                const char* base = strrchr(n,'/');
                base = base ? base+1 : n;
                if(!strcmp(base,want)) return img;
            }
        }
    }
    return nullptr;
}
static void* m(void* c,const char* n,int argc){ return cls_method(c,n,argc); }

static void *img_core,*img_game;
static void *cl_camera,*cl_object,*cl_v3,*cl_q4,*cl_smr,*cl_player,*cl_transform;
static void *mv_cammain,*mv_camt,*mv_tpos,*mv_trot,*mv_trotset,*mv_w2s,*mpw,*mph;
static void *mv_findobjs,*ov_player_type;
static void *mv_team,*mv_hp,*mv_spec,*mv_local,*mv_renders,*mv_smrb;
static pthread_mutex_t glock = PTHREAD_MUTEX_INITIALIZER;
volatile int cfg_on=1, cfg_lines=1, cfg_headpt=1, cfg_auto=1, cfg_aimon=1, cfg_have=0;
volatile float cfg_dist=120.f, cfg_fov=25.f, cfg_smooth=6.f;
static volatile int aim_down=0;

struct Tgt { float sx,syb,syt,dist; };
static Tgt snap[24]; static int snap_n=0; static int sw=1, sh=1;

static inline void* iv(void* mo,void* o,void** a){
    void* ex=nullptr; void* r = rt_invoke(mo,o,a,&ex);
    return ex ? nullptr : r;
}
static inline int ib(void* mo,void* o,void** a){ void* r=iv(mo,o,a); return r?(int)*(int*)obj_unbox(r):-9999; }
static inline float fb(void* mo,void* o,void** a){ void* r=iv(mo,o,a); return r?*(float*)obj_unbox(r):0.f; }
struct V3 { float x,y,z; };
static V3 vb3(void* mo,void* o,void** a){ V3 v={0,0,0}; void* r=iv(mo,o,a); if(r) memcpy(&v,obj_unbox(r),12); return v; }
static inline void* inst(void* cls,void* val){ return val_box(cls,val); }

static void qe(float px,float py,float* qw,float* qx,float* qy,float* qz){
    float cy=cosf(py*.5f),sy=sinf(py*.5f),cp=cosf(px*.5f),sp=sinf(px*.5f);
    *qw=cy*cp; *qx=cy*sp; *qy=sy*cp; *qz=-sy*sp;
}
static void eq(float w,float x,float y,float z,float* pitch,float* yaw){
    float sp = -2.f*(y*z - w*x);
    sp = sp<-1.f?-1.f:(sp>1.f?1.f:sp);
    *pitch = asinf(sp);
    *yaw = atan2f(2.f*(x*z + w*y), 2.f*(w*w + z*z) - 1.f);
}

static void tick(){
    void* cam = iv(mv_cammain,nullptr,nullptr);
    if(!cam) return;
    void* ctrans = iv(mv_camt,cam,nullptr);
    if(!ctrans) return;
    V3 cpos = vb3(mv_tpos,ctrans,nullptr);
    int pw = ib(mpw,cam,nullptr), ph = ib(mph,cam,nullptr);
    if(pw<=0||ph<=0) return;
    void* trot = iv(mv_trot,ctrans,nullptr);
    float cw=1,cx=0,cyy=0,cz=0;
    if(trot) memcpy(&cw,obj_unbox(trot),16);
    float pt,pyaw; eq(cw,cx,cyy,cz,&pt,&pyaw);
    float cy_=cosf(pt),sy_=sinf(pt),cya=cosf(pyaw),sya=sinf(pyaw);
    float fwd_z = cy_*cya, fwd_y = sy_, fwd_x = cy_*sya;

    void* fa[1]={ov_player_type};
    void* arr = iv(mv_findobjs,nullptr,fa);
    Tgt tbuf[24]; int tn=0, best=-1; float bestang=1e9f, t_yaw=0, t_pitch=0;
    if(arr){
        Arr* a=(Arr*)arr;
        uintptr_t n=a->len; if(n>96)n=96;
        int myteam=-9999;
        for(uintptr_t i=0;i<n && myteam==-9999;i++){
            void* p=((void**)a->vector)[i];
            if(ib(mv_local,p,nullptr)==1) myteam=ib(mv_team,p,nullptr);
        }
        for(uintptr_t i=0;i<n;i++){
            void* p=((void**)a->vector)[i];
            if(!p || ib(mv_local,p,nullptr)==1) continue;
            int team=ib(mv_team,p,nullptr);
            if(team==myteam||team<0||team==2) continue;
            if(fb(mv_hp,p,nullptr)<=0) continue;
            if(ib(mv_spec,p,nullptr)==1) continue;
            void* tr=iv(mv_camt,p,nullptr); if(!tr) continue;
            V3 pos=vb3(mv_tpos,tr,nullptr);
            float lo=pos.y, hi=pos.y+1.75f, wx=pos.x, wz=pos.z;
            void* rl = iv(mv_renders,p,nullptr);
            if(rl){
                Arr* ra=(Arr*)rl;
                if(ra->len>0){
                    void* r0=((void**)ra->vector)[0];
                    if(r0){ void* bb=iv(mv_smrb,r0,nullptr); if(bb){
                        float b[6]; memcpy(b,obj_unbox(bb),24);
                        lo=b[1]-b[4]; hi=b[1]+b[4]; wx=b[0]; wz=b[2];
                    } }
                }
            }
            V3 bp={wx,lo,wz}, tp={wx,hi,wz};
            V3 tmp=bp; void* a1[2]; a1[0]=inst(cl_v3,&tmp); a1[1]=nullptr;
            V3 s2=vb3(mv_w2s,cam,a1);
            tmp=tp; a1[0]=inst(cl_v3,&tmp);
            V3 s1=vb3(mv_w2s,cam,a1);
            if(s1.z<=0.05f||s2.z<=0.05f) continue;
            float ady = cfg_headpt ? hi - 0.10f*(hi-lo) : lo + (hi-lo)*0.5f;
            float dx=pos.x-cpos.x, dy=ady-cpos.y, dz=pos.z-cpos.z;
            float dist=sqrtf(dx*dx+dy*dy+dz*dz);
            if(dist<1.f||dist>cfg_dist||tn>=24) continue;
            if(s1.x<-40||s1.x>pw+40||s1.y<-40||s1.y>ph+40) continue;
            tbuf[tn].sx=s1.x; tbuf[tn].syt=ph-s1.y; tbuf[tn].syb=ph-s2.y; tbuf[tn].dist=dist; tn++;
            float ang=acosf((dx*fwd_x+dy*fwd_y+dz*fwd_z)/dist);
            if(ang < cfg_fov*0.01745329f){
                float wy=atan2f(dx,dz), wp=-asinf(dy/dist);
                float ad=fabsf(ang)+fabsf(wy)*0.4f+fabsf(wp)*0.6f;
                if(ad<bestang){ bestang=ad; best=tn-1; t_yaw=wy; t_pitch=wp; }
            }
        }
    }
    pthread_mutex_lock(&glock);
    memcpy(snap,tbuf,sizeof(Tgt)*tn); snap_n=tn; sw=pw; sh=ph;
    pthread_mutex_unlock(&glock);
    // aim: rotate camera toward chosen head/body point
    if(cfg_aimon && (cfg_auto||aim_down) && best>=0){
        // recompute aim world point y offset by head flag
        float p,yawc; eq(cw,cx,cyy,cz,&p,&yawc);
        float s=cfg_smooth; if(s<1)s=1;
        float np=p+(t_pitch-p)*(1.f/s);
        float ny=yawc+(t_yaw-yawc)*(1.f/s);
        if(ny>3.141593f)ny-=6.283185f; if(ny<-3.141593f)ny+=6.283185f;
        if(np>1.55f)np=1.55f; if(np<-1.55f)np=-1.55f;
        float qw,qx,qy,qz; qe(np,ny,&qw,&qx,&qy,&qz);
        float q[4]={qw,qx,qy,qz};
        void* qi=inst(cl_q4,q);
        void* a2[2]={qi,nullptr};
        iv(mv_trotset,ctrans,a2);
    }
}

static bool bind_all();

static void* loop(void*){
    for(int i=0;i<6000 && !dom_get();i++) usleep(300000);
    thr_attach(dom_get());
    for(int i=0;i<600;i++){ if(bind_all()) break; usleep(1000000); }
    cfg_have=1;
    for(;;){
        tick();
        usleep((cfg_aimon&&(cfg_auto||aim_down))?16000:50000);
    }
    return nullptr;
}

extern "C" __attribute__((visibility("default")))
jint JNICALL Java_com_fa_mod_MEntry_natStart(JNIEnv*, jclass){
    pthread_t t; pthread_create(&t,nullptr,loop,nullptr);
    return 0;
}
extern "C" __attribute__((visibility("default")))
jint JNICALL Java_com_fa_mod_MEntry_natCfg(JNIEnv*, jclass, jint esp, jfloat dist, jint lines,
        jint aim, jfloat fov, jfloat smooth, jint auto_, jint head){
    cfg_on=esp; cfg_dist=dist; cfg_lines=lines;
    cfg_aimon=aim; cfg_fov=fov; cfg_smooth=smooth; cfg_auto=auto_; cfg_headpt=head;
    return 0;
}
extern "C" __attribute__((visibility("default")))
jint JNICALL Java_com_fa_mod_MEntry_natKey(JNIEnv*, jclass, jint down){ aim_down=down; return 0; }
extern "C" __attribute__((visibility("default")))
jint JNICALL Java_com_fa_mod_MEntry_natSnap(JNIEnv* e, jclass, jfloatArray out){
    jfloat buf[104];
    int n;
    pthread_mutex_lock(&glock);
    for(int i=0;i<snap_n;i++){
        buf[i*4]=snap[i].sx; buf[i*4+1]=snap[i].syb; buf[i*4+2]=snap[i].syt; buf[i*4+3]=snap[i].dist;
    }
    n=snap_n; buf[98]=(float)sw; buf[99]=(float)sh;
    pthread_mutex_unlock(&glock);
    e->SetFloatArrayRegion(out,0,100,buf);
    return n;
}

static bool bind_all(){
    void* h=il2cpp_syms(); if(!h) return false;
    for(int i=0;i<400 && !(img_core=find_image("UnityEngine.CoreModule.dll"));i++) usleep(250000);
    if(!img_core) return false;
    img_game=find_image("Assembly-CSharp.dll");
    cl_camera=cls_by_name(img_core,"UnityEngine","Camera");
    cl_object=cls_by_name(img_core,"UnityEngine","Object");
    cl_v3=cls_by_name(img_core,"UnityEngine","Vector3");
    cl_q4=cls_by_name(img_core,"UnityEngine","Quaternion");
    cl_smr=cls_by_name(img_core,"UnityEngine","SkinnedMeshRenderer");
    cl_transform=cls_by_name(img_core,"UnityEngine","Transform");
    cl_player=img_game?cls_by_name(img_game,"","Player"):nullptr;
    if(!cl_player){
        void* d=dom_get(); Arr* a=(Arr*)dom_asms(d);
        if(a) for(uintptr_t i=0;i<a->len && !cl_player;i++){
            void* im=asm_img(((void**)a->vector)[i]);
            const char* nm=img_name(im);
            if(nm&&strstr(nm,"Assembly")) cl_player=cls_by_name(im,"","Player");
        }
    }
    if(!(cl_camera&&cl_object&&cl_v3&&cl_q4&&cl_smr&&cl_transform&&cl_player)) return false;
    mv_cammain=m(cl_camera,"get_main",0); mv_camt=m(cl_camera,"get_transform",0);
    mpw=m(cl_camera,"get_pixelWidth",0); mph=m(cl_camera,"get_pixelHeight",0);
    mv_w2s=m(cl_camera,"WorldToScreenPoint",1);
    mv_findobjs=m(cl_object,"FindObjectsOfType",1);
    mv_tpos=m(cl_transform,"get_position",0); mv_trot=m(cl_transform,"get_rotation",0);
    mv_trotset=m(cl_transform,"set_rotation",1);
    ov_player_type=type_obj(cls_get_type(cl_player));
    mv_team=m(cl_player,"get_TeamNumber",0); mv_hp=m(cl_player,"get_health",0);
    mv_spec=m(cl_player,"get_Spectating",0); mv_local=m(cl_player,"get_isLocalPlayer",0);
    mv_renders=m(cl_player,"get_ThirdPersonRenderers",0);
    mv_smrb=m(cl_smr,"get_bounds",0);
    return mv_cammain&&mv_camt&&mv_tpos&&mv_trot&&mv_trotset&&mv_w2s&&mpw&&mph
        &&mv_findobjs&&ov_player_type&&mv_team&&mv_hp&&mv_spec&&mv_local&&mv_renders&&mv_smrb;
}
