// SPDX-License-Identifier: Apache-2.0
import { spawnSync } from 'node:child_process';
import { mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { dirname, join, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

const smoke = dirname(fileURLToPath(import.meta.url));
const dir = resolve(smoke, '../src');
const llvm = process.argv[2] ?? process.env.ALA_VIEW_NDK_LLVM;
if (!llvm) throw Error('Pass the NDK LLVM bin directory or set ALA_VIEW_NDK_LLVM.');
const scratch = mkdtempSync(join(tmpdir(), 'ala-tool-view-check-'));
const view = readFileSync(join(dir, 'view_camera.c'), 'utf8').replaceAll('\r\n', '\n');
const scopes = readFileSync(join(dir, 'view_lifecycle_hook.c'), 'utf8').replaceAll('\r\n', '\n');
const cut = (text, start, end) => {
    const index = text.indexOf(start);
    if (index < 0 || text.indexOf(end, index) < 0) throw Error('Missing fixture boundary');
    return text.slice(index, text.indexOf(end, index));
};

const src = `
#include "view_camera.h"
#include <math.h>
#include <stddef.h>
#include <stdint.h>
typedef _Atomic(int) atomic_int;
typedef _Atomic(bool) atomic_bool;
#define atomic_load(x) __c11_atomic_load(x, __ATOMIC_SEQ_CST)
#define atomic_store(x,v) __c11_atomic_store(x,v,__ATOMIC_SEQ_CST)
typedef int pthread_mutex_t;
#define PTHREAD_MUTEX_INITIALIZER 0
static void pthread_mutex_lock(pthread_mutex_t *lock) { (void) lock; }
static unsigned unlock_count;
static void pthread_mutex_unlock(pthread_mutex_t *lock) { (void) lock; ++unlock_count; }
#define CLOCK_MONOTONIC 1
struct timespec { int64_t tv_sec; int32_t tv_nsec; };
static uint64_t test_clock = UINT64_C(1000000000);
static int clock_gettime(int kind, struct timespec *now) {
    (void) kind;
    now->tv_sec = test_clock / UINT64_C(1000000000);
    now->tv_nsec = test_clock % UINT64_C(1000000000);
    return 0;
}
#define JNIEXPORT
#define JNICALL
#define JNI_TRUE 1
typedef void JNIEnv;
typedef void *jclass;
typedef int32_t jint;
typedef float jfloat;
typedef bool jboolean;
${cut(view,'#define CAP_NEAR_CLIP','bool view_camera_prepare(')}
${cut(view,'bool view_camera_requested(', 'JNIEXPORT jfloatArray')}
typedef struct {unsigned char p[UNITY_CACHED_PTR]; void *identity;
                float fov, near, far; vec3_t pos; quat_t rot;} object_t;
static object_t main_cam, mirror, car, alias;
static void *current = &main_cam;
static void *held;
static _Alignas(void *) unsigned char controller[0x1B8], player[CAR_INPUTS + sizeof(void *)];
static _Alignas(void *) unsigned char inputs[CAR_INPUTS_MODIFIER + sizeof(void *)];
static void *get_player(void *c, void *m) { (void)c; (void)m; return player; }
static void *transform(void *object) { return object == player ? &alias : object; }
static void get_pos(void *o, vec3_t *v) { *v=((object_t *)o)->pos; }
static void set_pos(void *o, vec3_t *v) { ((object_t *)o)->pos=*v; }
static void get_rot(void *o, quat_t *q) { *q=((object_t *)o)->rot; }
static void set_rot(void *o, quat_t *q) { ((object_t *)o)->rot=*q; }
static float fov(void *o) {return ((object_t *)o)->fov;}
static void set_fov(void *o,float v) {((object_t *)o)->fov=v;}
static float near(void *o) {return ((object_t *)o)->near;}
static void set_near(void *o,float v) {((object_t *)o)->near=v;}
static float far(void *o) {return ((object_t *)o)->far;}
static uint32_t hold(void *o, bool pinned) {(void)pinned; held=o; return 19;}
static void *get_held(uint32_t h) {return h==19 ? held : NULL;}
static void release(uint32_t h) {if(h==19) held=NULL;}
static void velocity(void *o,vec3_t *v) {(void)o; *v=(vec3_t){0,0,70};}
static bool is_unity_alive(void *o) {return alive(o);}
static bool resolve_camera_icalls(void) {return true;}
static bool prepare_view_camera(void) {return true;}
void view_camera_set_unavailable(view_availability_t reason) {atomic_store(&unavailable_reason, reason);}
static void *cam_zoom_get_main_camera(void *o) {(void)o; return current;}
static pthread_mutex_t g_state_lock;
static int g_scope_depth;
static unsigned g_replay_scope_depth;
static bool g_scope_saw_replay;
static void (*g_replay_tv_orig)(void *, void *);
static atomic_bool g_hooks_installed=true;
static void *g_scope_cam, *g_zoomed_cam;
static void *g_current_odo=&car;
static bool g_has_logical_state, g_wrote_fov,g_wrote_position,g_wrote_rotation,g_wrote_near;
static float g_logical_near,g_logical_fov,g_last_applied_near,g_last_applied_fov;
static vec3_t g_logical_local_pos,g_last_applied_local_pos;
static quat_t g_logical_local_rot,g_last_applied_local_rot;
static float (*g_cam_get_fov)(void *)=fov, (*g_cam_get_near)(void *)=near, (*g_cam_get_far)(void *)=far;
static void (*g_cam_set_fov)(void *,float)=set_fov, (*g_cam_set_near)(void *,float)=set_near;
static void *(*g_comp_get_transform)(void *)=transform;
static void (*g_tr_get_pos)(void *,vec3_t *)=get_pos, (*g_tr_get_local_pos)(void *,vec3_t *)=get_pos;
static void (*g_tr_set_pos)(void *,vec3_t *)=set_pos, (*g_tr_set_local_pos)(void *,vec3_t *)=set_pos;
static void (*g_tr_get_rot)(void *,quat_t *)=get_rot, (*g_tr_get_local_rot)(void *,quat_t *)=get_rot;
static void (*g_tr_set_rot)(void *,quat_t *)=set_rot, (*g_tr_set_local_rot)(void *,quat_t *)=set_rot;
static uint32_t g_view_camera_handle;
static uint32_t (*g_hold_camera)(void *,bool)=hold;
static void *(*g_get_held_camera)(uint32_t)=get_held;
static void (*g_release_camera)(uint32_t)=release;
${cut(scopes,'static float vec3_dist_sq(', 'static void *cam_zoom_get_main_camera(')}
${cut(scopes,'static void release_view_camera(', '// odometerHandler &')}
#define CHECK(x) do {if (!(x)) return __LINE__;} while (0)
${cut(scopes,'static void proxy_replay_tv_handling(', 'static void proxy_cm_brain_push_state(')}
static void replay_nested_late(void *self, void *method) {
    (void)self; (void)method;
    bool inner=cam_zoom_begin_logic_scope(true,current);
    cam_zoom_end_logic_scope(inner,true,controller);
}
static void set_profile(int slot, float fov, float x, float y, float z, float pitch, float yaw,
                        float roll, float near_clip) {
    Java_tools_alamobile_mod_NativeBridge_setRaceCameraProfile(NULL,NULL,slot,
        fov,x,y,z,pitch,yaw,roll,0,0,0,0,0,0,near_clip,0,0,.36f,145,300,6,.12f,0,0);
}
static bool equal(float a,float b) {return fabsf(a-b)<.0005f;}
static bool loop(int index) {
    test_clock += FRAME_60_NS;
    *(int32_t *)(controller + CAMERA_VIEW_INDEX)=index;
    bool parent=cam_zoom_begin_logic_scope(false,NULL);
    bool wrong=cam_zoom_begin_logic_scope(true,current == &mirror ? &main_cam : &mirror);
    bool inner=cam_zoom_begin_logic_scope(true,current);
    bool restored=equal(((object_t *)current)->fov,60) && !wrong;
    cam_zoom_end_logic_scope(inner,true,controller);
    cam_zoom_end_logic_scope(parent,true,NULL);
    return restored;
}

int exercise_integrated(void) {
    main_cam=(object_t){.identity=&main_cam,.fov=60,.near=.3f,.far=900,.rot={0,0,0,1}};
    mirror=main_cam;
    mirror.identity=&mirror;
    car=(object_t){.identity=&car,.rot={0,0,0,1}};
    alias=car;
    *(void **)(controller + CAMERA_TARGET_BODY)=&car;
    *(void **)(player + CAR_INPUTS)=inputs;
    *(void **)(player + UNITY_CACHED_PTR)=player;
    *(void **)(inputs + UNITY_CACHED_PTR)=inputs;
    api.transform=transform; api.rotation=get_rot; api.player_car=get_player; api.velocity=velocity;
    atomic_store(&supported,true);
    atomic_store(&enabled,true);
    view_camera_reset(true);
    set_profile(COCKPIT,50,.1f,.08f,-.045f,2,1,2,.08f);
    set_profile(T_CAM,55,0,.06f,0,0,0,0,0);
    set_profile(T_CAM_ALT,58,0,.04f,0,0,0,0,0);
    CHECK(loop(1));
    CHECK(equal(main_cam.fov,50) && equal(main_cam.near,.08f) && equal(main_cam.pos.x,.1f));
    CHECK(equal(mirror.fov,60) && !camera_same_rotation(main_cam.rot,car.rot));
    CHECK(loop(1) && equal(main_cam.fov,50) && equal(main_cam.pos.x,.1f));
    Java_tools_alamobile_mod_NativeBridge_setRaceCameraPreview(NULL,NULL,true,shared.epoch);
    CHECK(loop(1) && equal(main_cam.fov,60) && equal(main_cam.near,.3f) && equal(main_cam.pos.x,0));
    Java_tools_alamobile_mod_NativeBridge_setRaceCameraPreview(NULL,NULL,false,shared.epoch);
    CHECK(loop(1) && equal(main_cam.fov,60));
    for(int i=0; i<4; i++) CHECK(loop(1));
    CHECK(main_cam.fov>50 && main_cam.fov<60 && main_cam.pos.x>0 && main_cam.pos.x<.1f);
    for(int i=0; i<4; i++) CHECK(loop(1));
    CHECK(equal(main_cam.fov,50) && equal(main_cam.near,.08f));
    CHECK(loop(2) && equal(main_cam.fov,55) && equal(main_cam.near,.3f));
    CHECK(loop(3) && equal(main_cam.fov,58));
    controller[CAMERA_IS_PIT]=1;
    CHECK(loop(3) && equal(main_cam.fov,60) && !held);
    controller[CAMERA_IS_PIT]=0;
    alias.identity=&alias;
    CHECK(loop(2) && equal(main_cam.fov,60));
    alias.identity=&car;
    CHECK(loop(2) && equal(main_cam.fov,55) && !shared.status.hud_override);
    atomic_store(&enabled,false);
    CHECK(!cam_zoom_begin_logic_scope(false,NULL));
    CHECK(equal(main_cam.fov,60) && equal(main_cam.pos.x,0) && !held);
    atomic_store(&enabled,true);
    CHECK(loop(3) && shared.status.profile == T_CAM_ALT && equal(main_cam.fov,58));
    controller[CAMERA_IS_PIT]=1;
    CHECK(loop(3) && shared.status.in_pit && !shared.status.hud_override);
    controller[CAMERA_IS_PIT]=0;
    CHECK(loop(2) && equal(main_cam.fov,55) && equal(main_cam.pos.x,0));
    CHECK(!shared.status.in_pit && !shared.status.hud_override && shared.status.ready);
    unsigned before_publish=unlock_count;
    set_profile(T_CAM,56,0,.07f,0,0,0,0,.12f);
    CHECK(unlock_count == before_publish + 1);
    CHECK(equal(shared.profiles[T_CAM].pose.fov,56) && equal(shared.profiles[T_CAM].dynamics.near_clip,.12f));
    CHECK(loop(2) && equal(main_cam.fov,56) && equal(main_cam.pos.y,.07f) && equal(main_cam.near,.12f));
    g_replay_tv_orig=replay_nested_late;
    bool enclosing=cam_zoom_begin_logic_scope(false,NULL);
    proxy_replay_tv_handling(NULL,NULL);
    replay_nested_late(NULL,NULL);
    cam_zoom_end_logic_scope(enclosing,true,NULL);
    CHECK(equal(main_cam.fov,60) && equal(main_cam.near,.3f) && !shared.status.ready);
    CHECK(loop(2) && equal(main_cam.fov,56) && equal(main_cam.near,.12f));
    current=&mirror;
    CHECK(loop(1) && equal(main_cam.fov,60) && equal(mirror.fov,50));
    atomic_store(&g_hooks_installed,false);
    CHECK(!cam_zoom_begin_logic_scope(false,NULL));
    CHECK(equal(mirror.fov,60) && equal(mirror.near,.3f));
    CHECK(atomic_load(&unavailable_reason)==VIEW_HOOKS_UNAVAILABLE);
    CHECK(!cam_zoom_begin_logic_scope(false,NULL));
    CHECK(equal(mirror.pos.x,0));
    atomic_store(&g_hooks_installed,true);
    cam_zoom_reset_main_thread_state(false);
    CHECK(equal(mirror.fov,60) && equal(mirror.near,.3f) && !held);
    return 0;
}
`;
try {
    const inputs = [join(dir, 'camera_dynamics.c'), join(scratch,'integrated.c')];
    writeFileSync(inputs[1],src);
    const objects = [join(scratch,'dynamics.o'),join(scratch,'integrated.o')];
    const exe = process.platform === 'win32' ? '.exe' : '';
    const run = (command, args) => {
        const result=spawnSync(join(llvm,command+exe),args,{stdio:'inherit'});
        if (result.error) throw result.error;
        if (result.status !== 0) throw Error(command+' failed with '+result.status);
    };
    for (const [index,input] of inputs.entries()) {
        run('clang',['-target','wasm32','-std=gnu11','-ffreestanding','-Wall','-Wextra','-Werror','-Wno-unused-function','-Wno-unused-variable','-O2','-I',smoke,'-I',dir,'-c',input,'-o',objects[index]]);
    }
    const wasm=join(scratch,'integrated.wasm');
    run('ld.lld',['-flavor','wasm','--no-entry','--allow-undefined','--export=exercise_integrated',...objects,'-o',wasm]);
    let instance;
    const memory=()=>new Uint8Array(instance.exports.memory.buffer);
    ({instance}=await WebAssembly.instantiate(readFileSync(wasm),{env:{
        fminf:Math.min,fmaxf:Math.max,sinf:Math.sin,cosf:Math.cos,atan2f:Math.atan2,expm1f:Math.expm1,
        memcpy:(d,s,n)=>{memory().copyWithin(d,s,s+n);return d;},memset:(d,c,n)=>{memory().fill(c,d,d+n);return d;},
    }}));
    const failed=instance.exports.exercise_integrated();
    if(failed) throw Error('Integrated camera fixture failed at generated line '+failed+'\n'+src.split('\n').slice(failed-3,failed+2).join('\n'));
    console.log('Integrated View lifecycle: nested restoration, mirror and owner exclusion, exact peek, 60 FPS blend, both T-Cams, pit, disabled restoration, atomic profile publication, nested replay and unavailable-hook fallback, camera switch and session reset passed.');
} finally {
    rmSync(scratch,{recursive:true,force:true});
}
