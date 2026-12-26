// SPDX-License-Identifier: Apache-2.0
// Compile the actual production proxies and installer against deterministic hook APIs.
// All addresses in this fixture are synthetic. Run with the NDK LLVM bin directory.
import {readFileSync,writeFileSync,mkdtempSync,unlinkSync,rmdirSync} from 'node:fs';
import {join,resolve,dirname} from 'node:path';
import {fileURLToPath} from 'node:url';
import {tmpdir} from 'node:os';
import {spawnSync} from 'node:child_process';

const src=resolve(dirname(fileURLToPath(import.meta.url)),'../src');
const llvm=process.argv[2] ?? process.env.ALA_VIEW_NDK_LLVM;
if(!llvm) throw Error('Set ALA_VIEW_NDK_LLVM or pass NDK LLVM bin');
const source=readFileSync(join(src,'view_lifecycle_hook.c'),'utf8');
const boundary=source.indexOf('// odometerHandler & camera lifecycle hooks');
if(boundary<0)throw Error('Production proxy boundary missing');
const runtime=readFileSync(join(src,'camera_runtime.c'),'utf8');
const codeStart=runtime.indexOf('bool camera_engine_code(');
if(codeStart<0)throw Error('Engine code validation missing');
const scratch=mkdtempSync(join(tmpdir(),'view-install-'));
const code=`
#include "view_lifecycle_hook.h"
#include "camera_runtime.h"
#include "view_camera.h"
#include <stddef.h>
#include <stdint.h>
typedef _Atomic(bool) atomic_bool;
typedef _Atomic(bool) atomic_flag;
#define ATOMIC_FLAG_INIT false
#define atomic_load(x) __c11_atomic_load((x),__ATOMIC_SEQ_CST)
#define atomic_store(x,v) __c11_atomic_store((x),(v),__ATOMIC_SEQ_CST)
#define atomic_flag_test_and_set(x) __c11_atomic_exchange((x),true,__ATOMIC_SEQ_CST)
#define atomic_flag_clear(x) __c11_atomic_store((x),false,__ATOMIC_SEQ_CST)

#define LOGE(...) ((void)0)
#define LOGI(...) ((void)0)
static atomic_bool g_hooks_installed;
static view_lifecycle_config_t g_cfg;
static uintptr_t g_engine_base;
static void *g_awake_orig,*g_awake_stub,*g_update_orig,*g_update_stub,*g_destroy_orig,*g_destroy_stub;
static void *g_car_cam_late_orig,*g_car_cam_late_stub,*g_set_box_cam_orig,*g_set_box_cam_stub;
static void *g_change_view_orig,*g_change_view_stub,*g_replay_tv_orig,*g_replay_tv_stub;
static void *g_cm_push_orig,*g_cm_push_stub;
static void *g_current_odo,*g_scope_cam;
static unsigned g_replay_scope_depth;
static bool g_scope_saw_replay;
static int g_state_lock, view_calls, original_calls, probe_count, hook_count, unhook_count;
static int fail_index, fail_unhook_index, error_reason, reentrant_accepted;
static void pthread_mutex_lock(int *lock){(void)lock;++view_calls;}
static void pthread_mutex_unlock(int *lock){(void)lock;++view_calls;}
static void cam_zoom_reset_main_thread_state(bool race){(void)race;++view_calls;}
static bool cam_zoom_begin_logic_scope(bool match,void *cam){(void)match;(void)cam;++view_calls;return false;}
static void cam_zoom_end_logic_scope(bool scope,bool allow,void *controller){(void)scope;(void)allow;(void)controller;++view_calls;}
static void *cam_zoom_get_main_camera(void *odo){(void)odo;++view_calls;return NULL;}
void view_camera_sample(void *controller,void *camera){(void)controller;(void)camera;++view_calls;}
void view_camera_set_unavailable(view_availability_t reason){error_reason=reason;}
static int memcmp(const void *a,const void *b,size_t n){
    const unsigned char *x=a,*y=b;
    for(size_t i=0;i<n;++i)if(x[i]!=y[i])return (int)x[i]-(int)y[i];
    return 0;
}
int camera_engine_find(camera_engine_t *engine,const unsigned char *id,size_t size){
    ++probe_count;
    if(size!=20 || id[0]!=42)return -1;
    *engine=(camera_engine_t){.base=0x10000,.code_start=0x100,.code_limit=0x1000};
    return 1;
}
${runtime.slice(codeStart)}
static void *active[8];
static void *proxy_functions[8];
static void *registered[8];
static void original_simple(void *self,void *method){(void)self;(void)method;++original_calls;}
static void original_box(void *self,bool pit,void *method){(void)self;(void)pit;(void)method;++original_calls;}
static void *original_change(void *self,int favourite,void *method){(void)self;(void)favourite;(void)method;++original_calls;return (void *)17;}
static void original_brain(void *self,void *state,void *method){(void)self;(void)state;(void)method;++original_calls;}

static void invoke_proxy(int index){
    void *proxy=proxy_functions[index], *self=(void *)3;
    switch(index){
        case 4: ((void (*)(void *,bool,void *))proxy)(self,true,NULL);break;
        case 5: if(((void *(*)(void *,int,void *))proxy)(self,1,NULL)!=(void *)17)++view_calls;break;
        case 7: ((void (*)(void *,void *,void *))proxy)(self,NULL,NULL);break;
        default: ((void (*)(void *,void *))proxy)(self,NULL);
    }
}
static void *shadowhook_hook_sym_addr(void *address,void *proxy,void **original){
    int index=(int)(((uintptr_t)address-0x10100)/4);
    ++hook_count;
    if(hook_count==fail_index)return NULL;
    *original=index==4?(void *)original_box:index==5?(void *)original_change:index==7?(void *)original_brain:(void *)original_simple;
    active[index]=address;
    proxy_functions[index]=proxy;
    // An original callback may run while installation is still in progress.
    invoke_proxy(index);
    if(view_lifecycle_install_hooks(&g_cfg))++reentrant_accepted;
    return address;
}
static int shadowhook_unhook(void *stub){
    int index=(int)(((uintptr_t)stub-0x10100)/4);
    ++unhook_count;
    if(index==fail_unhook_index)return -1;
    active[index]=NULL;
    return 0;
}
static int shadowhook_get_errno(void){return 7;}
static const char *shadowhook_to_errmsg(int error){(void)error;return "mock failure";}
static const char *names[]={"view.Awake","view.Update","view.OnDestroy","view.Late","view.Box","view.Change","view.Replay","view.Cinemachine"};
static void crash_hook_register(const char *name,void *address){
    for(int i=0;i<8;++i){
        const char *a=name,*b=names[i];
        while(*a && *a==*b){++a;++b;}
        if(*a==*b){registered[i]=address;return;}
    }
}
${source.slice(boundary)}
#define CHECK(x) do {if(!(x))return __LINE__;}while(0)
static view_lifecycle_config_t config(void){
    return (view_lifecycle_config_t){
       .odo_awake_offset=0x100,.odo_update_offset=0x104,.odo_on_destroy_offset=0x108,
       .odo_camera_main_field=0x80,.car_cam_late_update_call_offset=0x10c,
       .car_cam_set_box_cam_offset=0x110,.car_cam_change_view_offset=0x114,
       .car_cam_my_camera_field=0x88,.replay_tv_handling_offset=0x118,
       .cm_brain_push_state_offset=0x11c,.view_get_player_car_offset=0x120};
}
static bool no_active(void){
    for(int i=0;i<8;++i)if(active[i]||registered[i])return false;
    return !g_awake_stub && !g_update_stub && !g_destroy_stub && !g_car_cam_late_stub &&
        !g_set_box_cam_stub && !g_change_view_stub && !g_replay_tv_stub && !g_cm_push_stub;
}
int exercise_retries(void){
    view_lifecycle_config_t cfg=config();
    fail_unhook_index=-1;
    CHECK(!view_lifecycle_install_hooks(NULL)&&hook_count==0);
    CHECK(!view_lifecycle_install_hooks(&cfg)&&probe_count==0&&hook_count==0);
    cfg.view_engine_build_id[0]=1;
    CHECK(!view_lifecycle_install_hooks(&cfg)&&error_reason==VIEW_ENGINE_MISMATCH&&hook_count==0);
    cfg.view_engine_build_id[0]=42;
    cfg.cm_brain_push_state_offset=0x1004;
    CHECK(!view_lifecycle_install_hooks(&cfg)&&hook_count==0);
    cfg.cm_brain_push_state_offset=0x11c;
    cfg.view_get_player_car_offset=0;
    CHECK(!view_lifecycle_install_hooks(&cfg)&&hook_count==0);
    cfg.view_get_player_car_offset=0x120;
    cfg.car_cam_my_camera_field=0;
    CHECK(!view_lifecycle_install_hooks(&cfg)&&hook_count==0);
    cfg.car_cam_my_camera_field=0x88;
    // Every possible partial failure is cleaned up and allows a fresh install.
    for(int i=1;i<=8;++i){
        hook_count=unhook_count=original_calls=0;
        fail_index=i;
        CHECK(!view_lifecycle_install_hooks(&cfg));
        CHECK(hook_count==i&&unhook_count==i-1&&original_calls==i-1);
        CHECK(no_active()&&!atomic_load(&g_hooks_installed)&&!g_rollback_failed);
        CHECK(view_calls==0&&reentrant_accepted==0&&g_current_odo==NULL);
    }
    fail_index=0;hook_count=original_calls=0;
    CHECK(view_lifecycle_install_hooks(&cfg)&&hook_count==8&&original_calls==8&&atomic_load(&g_hooks_installed));
    CHECK(view_lifecycle_install_hooks(&cfg)&&hook_count==8&&view_calls==0&&reentrant_accepted==0);
    return 0;
}
int exercise_quarantine(void){
    view_lifecycle_config_t cfg=config();
    cfg.view_engine_build_id[0]=42;
    fail_index=4;fail_unhook_index=2;
    CHECK(!view_lifecycle_install_hooks(&cfg)&&hook_count==4&&unhook_count==3);
    CHECK(g_rollback_failed&&!atomic_load(&g_hooks_installed));
    CHECK(g_destroy_stub==active[2]&&registered[2]==active[2]&&active[2]!=NULL);
    CHECK(!g_awake_stub&&!g_update_stub&&!active[0]&&!active[1]&&!registered[0]&&!registered[1]);
    int calls=original_calls;invoke_proxy(2);
    CHECK(original_calls==calls+1&&view_calls==0&&g_current_odo==NULL);
    int probes=probe_count;
    fail_index=0;fail_unhook_index=-1;
    CHECK(!view_lifecycle_install_hooks(&cfg)&&hook_count==4&&unhook_count==3&&probe_count==probes);
    CHECK(g_destroy_stub==active[2]&&error_reason==VIEW_HOOKS_UNAVAILABLE);
    return 0;
}
`;
const exe=process.platform==='win32'?'.exe':'';
const run=(name,args)=>{
    const result=spawnSync(join(llvm,name+exe),args,{stdio:'inherit'});
    if(result.error||result.status!==0)throw Error(name+' failed '+result.status+' '+result.error);
};
try{
    const input=join(scratch,'fixture.c'),object=join(scratch,'fixture.o'),wasm=join(scratch,'fixture.wasm');
    writeFileSync(input,code);
    run('clang',['-target','wasm32','-std=gnu11','-ffreestanding','-Werror','-O2','-I',src,'-c',input,'-o',object]);
    run('ld.lld',['-flavor','wasm','--no-entry','--allow-undefined','--export=exercise_retries','--export=exercise_quarantine',object,'-o',wasm]);
    const bytes=readFileSync(wasm);
    // A new instance models a new process after a quarantined exit.
    for(const [label,scenario] of [['retries','exercise_retries'],['quarantine','exercise_quarantine'],['new-process-reinitialization','exercise_retries']]){
        const {instance}=await WebAssembly.instantiate(bytes,{env:{memset:()=>{throw Error('unexpected memset')}}});
        const result=instance.exports[scenario]();
        if(result)throw Error(scenario+' assertion at generated C line '+result+'; '+input);
        console.log('PASS '+label);
    }
    for(const file of [input,object,wasm]) unlinkSync(file);
    rmdirSync(scratch);
}catch(error){console.error('Fixture preserved at '+scratch);throw error;}
