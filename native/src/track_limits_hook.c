// ═══════════════════════════════════════════════════════════════════════════
// track_limits_hook.c — 显示实际赛道边界（showTrackLimits）
//
// 反汇编实证（Ala Mobile 8.1.0 正式版 / versionCode 200155）：
//   1. multithreadWheelManager.Start() @ 0x1799698
//      扫描场景内所有 Collider，将 sharedMaterial == trackMaterial(0x180)
//      的实例 ID 填入 trackColliderIds (NativeArray<int> @ 0x188)，并登记到
//      colliderCache (Dictionary<int, Collider> @ 0x178)。
//   2. multithreadWheelManager.FindColliderByInstanceID(int) @ 0x179A7D0
//      由 ID 直接取回对应的托管 Collider 对象。
//   3. UnityEngine.MeshCollider（全部赛道 Mesh 均 isReadable=false）：
//      - 托管对象 +0x10 = Object.m_CachedPtr（C++ MeshCollider*）
//      - C++ MeshCollider +0x48 = physx::PxShape*（NpShape*）
//      - NpShape vtable[+0x80] = PxShape::getTriangleMeshGeometry(PxTriangleMeshGeometry&)
//        返回 bool（1=三角网格）；成功时 geom+0x28 = physx::PxTriangleMesh* (Gu::TriangleMesh*)
//      - Gu::TriangleMesh vtable：
//        +0x30: getNbVertices()          -> *(uint32_t*)(mesh + 0x1C)
//        +0x38: getVertices()            -> *(const float**)(mesh + 0x28) (PxVec3[])
//        +0x50: getNbTriangles()         -> *(uint32_t*)(mesh + 0x20)
//        +0x58: getTriangles()           -> *(const void**)(mesh + 0x30)
//        +0x60: getTriangleMeshFlags()   -> *(uint8_t*)(mesh + 0x5C), bit 1 (0x02) = 16-bit indices
//   4. 几何外轮廓提取：
//      - 将全部 TrackMaterial MeshCollider 顶点经 Transform.localToWorldMatrix 变至世界坐标；
//      - 对每个网格按 2cm 量化焊接后拆分为连通分量，以 XZ 面积最大分量为主赛道，
//        仅保留主赛道及与主赛道直接相连的分量（剔除被缓冲区隔开的逃生道、孤立车库地板
//        object_1_object_1/boxPav/Default_Default 及退化碎片）；
//      - 构建 4.0m 2D 空间网格索引全部保留的合法三角形；
//      - 对每个保留分量提取出现次数 == 1 的开放边界边，剔除原版漏面 V 形缺口切边
//        （<0.75m 短边两端探针）与跨缺口横杠（沿切向 ±0.35m 双侧探测），长边按 1.0m
//        细分沿 XZ 外法向探测 +0.18m / +0.40m（|Δy|<1.5m）剔除内部接缝；
//      - 合并连续保留子段，生成单张贴地 3D 蓝带 Mesh（宽 0.22m、向内铺开顺应三角形坡度、
//        离地 1.0cm 消除悬空透视偏移、高亮电光天蓝 #29E3FF、Sprites/Default renderQueue=3100）。
// ═══════════════════════════════════════════════════════════════════════════
#include "track_limits_hook.h"
#include "native_log.h"
#include "crash_hook.h"
#include "shadowhook.h"

#include <dlfcn.h>
#include <elf.h>
#include <inttypes.h>
#include <link.h>
#include <math.h>
#include <stdatomic.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>

#define LOGI(...) NLOGI(__VA_ARGS__)
#define LOGW(...) NLOGW(__VA_ARGS__)
#define LOGE(...) NLOGE(__VA_ARGS__)

// ── 结构体偏移常量（8.1.0 正式版 / Unity 2022.3.62f3 / PhysX 4.1 实证）──
#define OFF_MWM_TRACK_COLLIDER_IDS     0x188  // NativeArray<int> (ptr@+0, len@+8)
#define OFF_UNITY_OBJ_CACHED_PTR       0x10   // UnityEngine.Object.m_CachedPtr
#define OFF_NATIVE_COLLIDER_PX_SHAPE   0x48   // Unity C++ Collider::m_Shape (PxShape*)
#define VT_PX_SHAPE_GET_TRI_MESH_GEOM  0x80   // NpShape::getTriangleMeshGeometry
#define VT_PX_TRI_MESH_GET_NB_VERTS    0x30   // Gu::TriangleMesh::getNbVertices
#define VT_PX_TRI_MESH_GET_VERTS       0x38   // Gu::TriangleMesh::getVertices
#define VT_PX_TRI_MESH_GET_NB_TRIS     0x50   // Gu::TriangleMesh::getNbTriangles
#define VT_PX_TRI_MESH_GET_TRIS        0x58   // Gu::TriangleMesh::getTriangles
#define OFF_PX_TRI_MESH_FLAGS          0x5C   // bit 1 (0x02) = e16_BIT_INDICES
#define IL2CPP_ARRAY_HEADER_SIZE       0x20   // 64-bit Il2CppArray header size

// ── 蓝带视觉参数 ──
#define RIBBON_WIDTH_M     0.22f  // 蓝带宽度 22cm（向赛道内侧铺开，外沿精确对齐边界）
#define RIBBON_Y_OFFSET_M  0.010f // 紧贴地面仅抬高 1.0cm（消除悬空透视偏移）
#define RIBBON_END_EXT_M   0.025f // 端点沿切线微延 2.5cm 消除弯道拐角楔形缝隙
#define SEAM_SUBDIV_M      1.0f   // 长边按 1.0m 细分，精确切分路肩/维修区起止点
#define SEAM_PROBE_NEAR_M  0.18f  // 外法向近探针距离
#define SEAM_PROBE_FAR_M   0.40f  // 外法向远探针距离
#define SEAM_TANGENT_BRIDGE_M 0.35f // 沿切向 ±35cm 双侧探测，跨越原版路肩 30cm 漏面缺口
#define STEM_MAX_LEN_M     0.75f  // V 形漏面缺口切边短边上限（两端探针滤除向内伸出的竖杠）
#define GAP_CLOSE_TOL_M    0.08f  // 端点连通判定半径（8cm 内视为已闭合）
#define GAP_BRIDGE_CORNER_M 0.65f // 允许 90° 路肩端头拐角桥接的最大距离
#define GAP_BRIDGE_MAX_M   1.60f  // 允许同向共线断口桥接的最大距离
#define COMP_MIN_TRIS      10u    // 过滤 <10 三角形的退化碎片
#define COMP_MIN_AREA_M2   5.0f   // 过滤 <5m² 垂直面/微碎片
#define SEAM_Y_TOL_M       1.50f  // 立体交叉（如铃鹿）防跨层误判高度容差
#define WELD_QUANT_M       0.02f  // 单网格顶点焊接量化步长 2cm
#define SPATIAL_CELL_M     4.0f   // 2D 空间网格单元格边长 4m

// ── 模块基址 & ELF 符号查找 ──
typedef struct {
    const char *name;
    uintptr_t base;
} mod_lookup_t;

static int find_module_cb(struct dl_phdr_info *info, size_t size, void *data) {
    (void) size;
    mod_lookup_t *ctx = (mod_lookup_t *) data;
    if (info->dlpi_name != NULL && strstr(info->dlpi_name, ctx->name) != NULL) {
        ctx->base = (uintptr_t) info->dlpi_addr;
        return 1;
    }
    return 0;
}

static uintptr_t get_module_base(const char *module_name) {
    mod_lookup_t ctx = { module_name, 0 };
    dl_iterate_phdr(find_module_cb, &ctx);
    return ctx.base;
}

static void *find_il2cpp_export(uintptr_t base, const char *name) {
    if (base == 0 || name == NULL) return NULL;
    Elf64_Ehdr *ehdr = (Elf64_Ehdr *) base;
    Elf64_Phdr *phdr = (Elf64_Phdr *) (base + ehdr->e_phoff);
    Elf64_Dyn *dyn = NULL;
    for (int i = 0; i < ehdr->e_phnum; i++) {
        if (phdr[i].p_type == PT_DYNAMIC) {
            dyn = (Elf64_Dyn *) (base + phdr[i].p_vaddr);
            break;
        }
    }
    if (dyn == NULL) return NULL;

    Elf64_Sym *symtab = NULL;
    const char *strtab = NULL;
    uint32_t *gnu_hash = NULL;
    for (Elf64_Dyn *d = dyn; d->d_tag != DT_NULL; d++) {
        switch (d->d_tag) {
            case DT_SYMTAB:   symtab   = (Elf64_Sym *) (base + d->d_un.d_ptr); break;
            case DT_STRTAB:   strtab   = (const char *) (base + d->d_un.d_ptr); break;
            case DT_GNU_HASH: gnu_hash = (uint32_t *) (base + d->d_un.d_ptr); break;
        }
    }
    if (symtab == NULL || strtab == NULL || gnu_hash == NULL) return NULL;

    uint32_t nbuckets = gnu_hash[0];
    uint32_t symoffset = gnu_hash[1];
    uint32_t bloom_size = gnu_hash[2];
    uint64_t *bloom = (uint64_t *) (gnu_hash + 4);
    uint32_t *buckets = (uint32_t *) (bloom + bloom_size);
    uint32_t *chain = buckets + nbuckets;

    uint32_t max_symidx = 0;
    for (uint32_t i = 0; i < nbuckets; i++) {
        if (buckets[i] > max_symidx) max_symidx = buckets[i];
    }
    if (max_symidx >= symoffset) {
        uint32_t ci = max_symidx - symoffset;
        while ((chain[ci] & 1U) == 0) ci++;
        max_symidx = symoffset + ci;
    }
    for (uint32_t i = 0; i <= max_symidx; i++) {
        Elf64_Sym *sym = &symtab[i];
        if (sym->st_name == 0 || ELF64_ST_TYPE(sym->st_info) != STT_FUNC) continue;
        if (strcmp(strtab + sym->st_name, name) == 0) {
            return (void *) (base + sym->st_value);
        }
    }
    return NULL;
}

// ── IL2CPP C API 函数指针 ──
typedef void *(*il2cpp_domain_get_t)(void);
typedef void **(*il2cpp_domain_get_assemblies_t)(void *domain, size_t *size);
typedef void *(*il2cpp_assembly_get_image_t)(void *assembly);
typedef void *(*il2cpp_class_from_name_t)(void *image, const char *ns, const char *name);
typedef void *(*il2cpp_class_get_methods_t)(void *klass, void **iter);
typedef const char *(*il2cpp_method_get_name_t)(void *method);
typedef uint32_t (*il2cpp_method_get_param_count_t)(void *method);
typedef const void *(*il2cpp_method_get_param_t)(void *method, uint32_t idx);
typedef void *(*il2cpp_class_from_type_t)(const void *type);
typedef const void *(*il2cpp_class_get_type_t)(void *klass);
typedef void *(*il2cpp_type_get_object_t)(const void *type);
typedef void *(*il2cpp_object_get_class_t)(void *obj);
typedef void *(*il2cpp_object_new_t)(void *klass);
typedef void *(*il2cpp_object_unbox_t)(void *obj);
typedef void *(*il2cpp_array_new_t)(void *elem_klass, uintptr_t length);
typedef void *(*il2cpp_string_new_t)(const char *str);
typedef void *(*il2cpp_runtime_invoke_t)(void *method, void *obj, void **params, void **exc);
typedef uint32_t (*il2cpp_gchandle_new_t)(void *obj, bool pinned);
typedef void *(*il2cpp_gchandle_get_target_t)(uint32_t gchandle);
typedef void (*il2cpp_gchandle_free_t)(uint32_t gchandle);

typedef struct {
    int state; // 0=未初始化 1=成功 2=失败
    il2cpp_domain_get_t domain_get;
    il2cpp_domain_get_assemblies_t domain_get_assemblies;
    il2cpp_assembly_get_image_t assembly_get_image;
    il2cpp_class_from_name_t class_from_name;
    il2cpp_class_get_methods_t class_get_methods;
    il2cpp_method_get_name_t method_get_name;
    il2cpp_method_get_param_count_t method_get_param_count;
    il2cpp_method_get_param_t method_get_param;
    il2cpp_class_from_type_t class_from_type;
    il2cpp_class_get_type_t class_get_type;
    il2cpp_type_get_object_t type_get_object;
    il2cpp_object_get_class_t object_get_class;
    il2cpp_object_new_t object_new;
    il2cpp_object_unbox_t object_unbox;
    il2cpp_array_new_t array_new;
    il2cpp_string_new_t string_new;
    il2cpp_runtime_invoke_t runtime_invoke;
    il2cpp_gchandle_new_t gchandle_new;
    il2cpp_gchandle_get_target_t gchandle_get_target;
    il2cpp_gchandle_free_t gchandle_free;

    // Unity 类
    void *cls_object;
    void *cls_component;
    void *cls_transform;
    void *cls_mesh_collider;
    void *cls_game_object;
    void *cls_mesh_filter;
    void *cls_mesh_renderer;
    void *cls_renderer;
    void *cls_mesh;
    void *cls_shader;
    void *cls_material;
    void *cls_texture;
    void *cls_texture2d;
    void *cls_vector3;
    void *cls_vector2;
    void *cls_color;
    void *cls_color32;
    void *cls_int32;
    void *cls_string;
    void *cls_type;

    // Unity MethodInfo
    void *mi_comp_get_transform;
    void *mi_tf_get_l2w;
    void *mi_go_ctor_name;
    void *mi_go_set_active;
    void *mi_go_add_component;
    void *mi_mf_set_shared_mesh;
    void *mi_ren_set_shared_mat;
    void *mi_ren_set_shadow_mode;
    void *mi_ren_set_recv_shadows;
    void *mi_mesh_ctor;
    void *mi_mesh_set_index_format;
    void *mi_mesh_set_vertices;
    void *mi_mesh_set_normals;
    void *mi_mesh_set_uv;
    void *mi_mesh_set_colors32;
    void *mi_mesh_set_triangles;
    void *mi_mesh_recalc_bounds;
    void *mi_shader_find;
    void *mi_mat_ctor_shader;
    void *mi_mat_set_color;
    void *mi_mat_set_main_tex;
    void *mi_mat_set_render_queue;
    void *mi_tex2d_get_white;
    void *mi_obj_destroy;
} unity_api_t;

static unity_api_t g_u = {0};

static void *find_class_across_assemblies(const char *ns, const char *name) {
    void *domain = g_u.domain_get();
    if (!domain) return NULL;
    size_t count = 0;
    void **assemblies = g_u.domain_get_assemblies(domain, &count);
    if (!assemblies) return NULL;
    for (size_t i = 0; i < count; i++) {
        void *img = g_u.assembly_get_image(assemblies[i]);
        if (!img) continue;
        void *cls = g_u.class_from_name(img, ns, name);
        if (cls) return cls;
    }
    return NULL;
}

// 按方法名 + 参数个数 + 可选参数 0 类指针精确匹配 MethodInfo（避开重载错配）
static void *find_method_exact(void *klass, const char *name, int argc, void *param0_cls) {
    if (!klass) return NULL;
    void *iter = NULL;
    void *m = NULL;
    while ((m = g_u.class_get_methods(klass, &iter)) != NULL) {
        const char *mname = g_u.method_get_name(m);
        if (!mname || strcmp(mname, name) != 0) continue;
        if ((int) g_u.method_get_param_count(m) != argc) continue;
        if (param0_cls != NULL && argc >= 1) {
            const void *pt = g_u.method_get_param(m, 0);
            if (!pt) continue;
            void *pcls = g_u.class_from_type(pt);
            if (pcls != param0_cls) continue;
        }
        return m;
    }
    return NULL;
}

static int ensure_unity_api(void) {
    if (g_u.state != 0) return g_u.state == 1;

    uintptr_t base = get_module_base("libil2cpp.so");
    if (base == 0) {
        g_u.state = 2;
        return 0;
    }

    #define RESOLVE_SYM(field, sym_name) do { \
        g_u.field = find_il2cpp_export(base, sym_name); \
        if (!g_u.field) { \
            LOGE("track_limits: missing il2cpp export %s", sym_name); \
            g_u.state = 2; \
            return 0; \
        } \
    } while (0)

    RESOLVE_SYM(domain_get,             "il2cpp_domain_get");
    RESOLVE_SYM(domain_get_assemblies,  "il2cpp_domain_get_assemblies");
    RESOLVE_SYM(assembly_get_image,     "il2cpp_assembly_get_image");
    RESOLVE_SYM(class_from_name,        "il2cpp_class_from_name");
    RESOLVE_SYM(class_get_methods,      "il2cpp_class_get_methods");
    RESOLVE_SYM(method_get_name,        "il2cpp_method_get_name");
    RESOLVE_SYM(method_get_param_count, "il2cpp_method_get_param_count");
    RESOLVE_SYM(method_get_param,       "il2cpp_method_get_param");
    RESOLVE_SYM(class_from_type,        "il2cpp_class_from_type");
    RESOLVE_SYM(class_get_type,         "il2cpp_class_get_type");
    RESOLVE_SYM(type_get_object,        "il2cpp_type_get_object");
    RESOLVE_SYM(object_get_class,       "il2cpp_object_get_class");
    RESOLVE_SYM(object_new,             "il2cpp_object_new");
    RESOLVE_SYM(object_unbox,           "il2cpp_object_unbox");
    RESOLVE_SYM(array_new,              "il2cpp_array_new");
    RESOLVE_SYM(string_new,             "il2cpp_string_new");
    RESOLVE_SYM(runtime_invoke,         "il2cpp_runtime_invoke");
    RESOLVE_SYM(gchandle_new,           "il2cpp_gchandle_new");
    RESOLVE_SYM(gchandle_get_target,    "il2cpp_gchandle_get_target");
    RESOLVE_SYM(gchandle_free,          "il2cpp_gchandle_free");
    #undef RESOLVE_SYM

    g_u.cls_object        = find_class_across_assemblies("UnityEngine", "Object");
    g_u.cls_component     = find_class_across_assemblies("UnityEngine", "Component");
    g_u.cls_transform     = find_class_across_assemblies("UnityEngine", "Transform");
    g_u.cls_mesh_collider = find_class_across_assemblies("UnityEngine", "MeshCollider");
    g_u.cls_game_object   = find_class_across_assemblies("UnityEngine", "GameObject");
    g_u.cls_mesh_filter   = find_class_across_assemblies("UnityEngine", "MeshFilter");
    g_u.cls_mesh_renderer = find_class_across_assemblies("UnityEngine", "MeshRenderer");
    g_u.cls_renderer      = find_class_across_assemblies("UnityEngine", "Renderer");
    g_u.cls_mesh          = find_class_across_assemblies("UnityEngine", "Mesh");
    g_u.cls_shader        = find_class_across_assemblies("UnityEngine", "Shader");
    g_u.cls_material      = find_class_across_assemblies("UnityEngine", "Material");
    g_u.cls_texture       = find_class_across_assemblies("UnityEngine", "Texture");
    g_u.cls_texture2d     = find_class_across_assemblies("UnityEngine", "Texture2D");
    g_u.cls_vector3       = find_class_across_assemblies("UnityEngine", "Vector3");
    g_u.cls_vector2       = find_class_across_assemblies("UnityEngine", "Vector2");
    g_u.cls_color         = find_class_across_assemblies("UnityEngine", "Color");
    g_u.cls_color32       = find_class_across_assemblies("UnityEngine", "Color32");
    g_u.cls_int32         = find_class_across_assemblies("System", "Int32");
    g_u.cls_string        = find_class_across_assemblies("System", "String");
    g_u.cls_type          = find_class_across_assemblies("System", "Type");

    if (!g_u.cls_object || !g_u.cls_component || !g_u.cls_transform ||
        !g_u.cls_mesh_collider || !g_u.cls_game_object || !g_u.cls_mesh_filter ||
        !g_u.cls_mesh_renderer || !g_u.cls_renderer || !g_u.cls_mesh ||
        !g_u.cls_shader || !g_u.cls_material || !g_u.cls_vector3 ||
        !g_u.cls_vector2 || !g_u.cls_color || !g_u.cls_color32 ||
        !g_u.cls_int32 || !g_u.cls_string || !g_u.cls_type) {
        LOGE("track_limits: failed to resolve required Unity/System classes");
        g_u.state = 2;
        return 0;
    }

    g_u.mi_comp_get_transform   = find_method_exact(g_u.cls_component,   "get_transform", 0, NULL);
    g_u.mi_tf_get_l2w           = find_method_exact(g_u.cls_transform,   "get_localToWorldMatrix", 0, NULL);
    g_u.mi_go_ctor_name         = find_method_exact(g_u.cls_game_object, ".ctor", 1, g_u.cls_string);
    g_u.mi_go_set_active        = find_method_exact(g_u.cls_game_object, "SetActive", 1, NULL);
    g_u.mi_go_add_component     = find_method_exact(g_u.cls_game_object, "AddComponent", 1, g_u.cls_type);
    g_u.mi_mf_set_shared_mesh   = find_method_exact(g_u.cls_mesh_filter, "set_sharedMesh", 1, g_u.cls_mesh);
    g_u.mi_ren_set_shared_mat   = find_method_exact(g_u.cls_renderer,    "set_sharedMaterial", 1, g_u.cls_material);
    g_u.mi_ren_set_shadow_mode  = find_method_exact(g_u.cls_renderer,    "set_shadowCastingMode", 1, NULL);
    g_u.mi_ren_set_recv_shadows = find_method_exact(g_u.cls_renderer,    "set_receiveShadows", 1, NULL);
    g_u.mi_mesh_ctor            = find_method_exact(g_u.cls_mesh,        ".ctor", 0, NULL);
    g_u.mi_mesh_set_index_format = find_method_exact(g_u.cls_mesh,       "set_indexFormat", 1, NULL);
    g_u.mi_mesh_set_vertices    = find_method_exact(g_u.cls_mesh,        "set_vertices", 1, NULL);
    g_u.mi_mesh_set_normals     = find_method_exact(g_u.cls_mesh,        "set_normals", 1, NULL);
    g_u.mi_mesh_set_uv          = find_method_exact(g_u.cls_mesh,        "set_uv", 1, NULL);
    g_u.mi_mesh_set_colors32    = find_method_exact(g_u.cls_mesh,        "set_colors32", 1, NULL);
    g_u.mi_mesh_set_triangles   = find_method_exact(g_u.cls_mesh,        "set_triangles", 1, NULL);
    g_u.mi_mesh_recalc_bounds   = find_method_exact(g_u.cls_mesh,        "RecalculateBounds", 0, NULL);
    g_u.mi_shader_find          = find_method_exact(g_u.cls_shader,      "Find", 1, g_u.cls_string);
    g_u.mi_mat_ctor_shader      = find_method_exact(g_u.cls_material,    ".ctor", 1, g_u.cls_shader);
    g_u.mi_mat_set_color        = find_method_exact(g_u.cls_material,    "set_color", 1, g_u.cls_color);
    g_u.mi_mat_set_main_tex     = find_method_exact(g_u.cls_material,    "set_mainTexture", 1, g_u.cls_texture);
    g_u.mi_mat_set_render_queue = find_method_exact(g_u.cls_material,    "set_renderQueue", 1, NULL);
    g_u.mi_tex2d_get_white      = g_u.cls_texture2d
        ? find_method_exact(g_u.cls_texture2d, "get_whiteTexture", 0, NULL) : NULL;
    g_u.mi_obj_destroy          = find_method_exact(g_u.cls_object,      "Destroy", 1, g_u.cls_object);

    if (!g_u.mi_comp_get_transform || !g_u.mi_tf_get_l2w || !g_u.mi_go_ctor_name ||
        !g_u.mi_go_set_active || !g_u.mi_go_add_component || !g_u.mi_mf_set_shared_mesh ||
        !g_u.mi_ren_set_shared_mat || !g_u.mi_mesh_ctor || !g_u.mi_mesh_set_vertices ||
        !g_u.mi_mesh_set_triangles || !g_u.mi_mesh_recalc_bounds || !g_u.mi_shader_find ||
        !g_u.mi_mat_ctor_shader || !g_u.mi_mat_set_color) {
        LOGE("track_limits: failed to resolve required Unity MethodInfos");
        g_u.state = 2;
        return 0;
    }

    g_u.state = 1;
    LOGI("track_limits: Unity IL2CPP reflection API resolved successfully");
    return 1;
}

// ── PhysX 4.1 碰撞网格只读结构体（仅按反汇编实证偏移访问）──
typedef struct {
    int32_t type;
    float scale_x, scale_y, scale_z;
    float rot_x, rot_y, rot_z, rot_w;
    uint8_t mesh_flags;
    uint8_t pad[7];
    void *triangle_mesh;
    uint8_t extra[16];
} px_tri_mesh_geom_t;

typedef struct {
    float x, y, z;
} vec3_t;

typedef struct {
    float x, y;
} vec2_t;

typedef struct {
    uint8_t r, g, b, a;
} color32_t;

typedef struct {
    vec3_t a, b, c;
    float min_x, max_x, min_y, max_y, min_z, max_z;
} world_tri_t;

typedef struct {
    vec3_t p0, p1;
    float in_x, in_z; // 指向赛道内部（合法区域）的 XZ 单位法向
    float in_dy;      // 按所属三角形真实横坡算出的内沿高度增量（防倾斜弯道翘起/埋地）
} ribbon_seg_t;

// ── 动态数组 ──
typedef struct {
    world_tri_t *data;
    uint32_t count;
    uint32_t cap;
} tri_vec_t;

typedef struct {
    ribbon_seg_t *data;
    uint32_t count;
    uint32_t cap;
} seg_vec_t;

static int tri_vec_push(tri_vec_t *v, const world_tri_t *t) {
    if (v->count >= v->cap) {
        uint32_t ncap = v->cap ? v->cap * 2 : 4096;
        world_tri_t *nd = (world_tri_t *) realloc(v->data, (size_t) ncap * sizeof(world_tri_t));
        if (!nd) return 0;
        v->data = nd;
        v->cap = ncap;
    }
    v->data[v->count++] = *t;
    return 1;
}

static int seg_vec_push(seg_vec_t *v, const ribbon_seg_t *s) {
    if (v->count >= v->cap) {
        uint32_t ncap = v->cap ? v->cap * 2 : 2048;
        ribbon_seg_t *nd = (ribbon_seg_t *) realloc(v->data, (size_t) ncap * sizeof(ribbon_seg_t));
        if (!nd) return 0;
        v->data = nd;
        v->cap = ncap;
    }
    v->data[v->count++] = *s;
    return 1;
}

// ── 2D 空间哈希网格（加速外侧点是否落在任意 TrackMaterial 三角形内的查询）──
typedef struct {
    int32_t gx, gz;
    uint32_t head; // 指向 nodes[] 的索引，UINT32_MAX 为空
    uint8_t used;
} grid_bucket_t;

typedef struct {
    uint32_t tri_idx;
    uint32_t next;
} grid_node_t;

typedef struct {
    grid_bucket_t *buckets;
    uint32_t bucket_mask;
    grid_node_t *nodes;
    uint32_t node_count;
    uint32_t node_cap;
} spatial_grid_t;

static inline uint32_t hash_2i(int32_t a, int32_t b) {
    uint64_t x = ((uint64_t) (uint32_t) a << 32) | (uint32_t) b;
    x ^= x >> 33;
    x *= 0xff51afd7ed558ccdULL;
    x ^= x >> 33;
    x *= 0xc4ceb9fe1a85ec53ULL;
    x ^= x >> 33;
    return (uint32_t) x;
}

static int grid_init(spatial_grid_t *g, uint32_t tri_count) {
    memset(g, 0, sizeof(*g));
    uint32_t bcap = 4096;
    while (bcap < tri_count * 2 && bcap < (1u << 18)) bcap <<= 1;
    g->buckets = (grid_bucket_t *) calloc(bcap, sizeof(grid_bucket_t));
    if (!g->buckets) return 0;
    g->bucket_mask = bcap - 1;
    g->node_cap = tri_count * 4 + 256;
    g->nodes = (grid_node_t *) malloc((size_t) g->node_cap * sizeof(grid_node_t));
    if (!g->nodes) {
        free(g->buckets);
        g->buckets = NULL;
        return 0;
    }
    return 1;
}

static void grid_free(spatial_grid_t *g) {
    free(g->buckets);
    free(g->nodes);
    memset(g, 0, sizeof(*g));
}

static int grid_insert(spatial_grid_t *g, int32_t gx, int32_t gz, uint32_t tri_idx) {
    if (g->node_count >= g->node_cap) {
        uint32_t ncap = g->node_cap * 2;
        grid_node_t *nn = (grid_node_t *) realloc(g->nodes, (size_t) ncap * sizeof(grid_node_t));
        if (!nn) return 0;
        g->nodes = nn;
        g->node_cap = ncap;
    }
    uint32_t h = hash_2i(gx, gz) & g->bucket_mask;
    for (uint32_t step = 0; step <= g->bucket_mask; step++) {
        uint32_t idx = (h + step) & g->bucket_mask;
        grid_bucket_t *b = &g->buckets[idx];
        if (!b->used) {
            b->used = 1;
            b->gx = gx;
            b->gz = gz;
            b->head = UINT32_MAX;
        }
        if (b->gx == gx && b->gz == gz) {
            uint32_t ni = g->node_count++;
            g->nodes[ni].tri_idx = tri_idx;
            g->nodes[ni].next = b->head;
            b->head = ni;
            return 1;
        }
    }
    return 0;
}

static int grid_point_in_any_tri(const spatial_grid_t *g, const tri_vec_t *tris,
                                 float px, float py, float pz, uint32_t skip_tri_idx) {
    int32_t gx = (int32_t) floorf(px / SPATIAL_CELL_M);
    int32_t gz = (int32_t) floorf(pz / SPATIAL_CELL_M);
    uint32_t h = hash_2i(gx, gz) & g->bucket_mask;
    for (uint32_t step = 0; step <= g->bucket_mask; step++) {
        uint32_t idx = (h + step) & g->bucket_mask;
        const grid_bucket_t *b = &g->buckets[idx];
        if (!b->used) return 0;
        if (b->gx == gx && b->gz == gz) {
            for (uint32_t ni = b->head; ni != UINT32_MAX; ni = g->nodes[ni].next) {
                uint32_t ti = g->nodes[ni].tri_idx;
                if (ti == skip_tri_idx) continue;
                const world_tri_t *t = &tris->data[ti];
                if (px < t->min_x - 0.01f || px > t->max_x + 0.01f) continue;
                if (pz < t->min_z - 0.01f || pz > t->max_z + 0.01f) continue;
                if (py < t->min_y - SEAM_Y_TOL_M || py > t->max_y + SEAM_Y_TOL_M) continue;

                float ax = t->a.x, az = t->a.z;
                float v0x = t->c.x - ax, v0z = t->c.z - az;
                float v1x = t->b.x - ax, v1z = t->b.z - az;
                float v2x = px - ax,     v2z = pz - az;
                float d00 = v0x * v0x + v0z * v0z;
                float d01 = v0x * v1x + v0z * v1z;
                float d02 = v0x * v2x + v0z * v2z;
                float d11 = v1x * v1x + v1z * v1z;
                float d12 = v1x * v2x + v1z * v2z;
                float denom = d00 * d11 - d01 * d01;
                if (fabsf(denom) < 1e-8f) continue;
                float inv = 1.0f / denom;
                float u = (d11 * d02 - d01 * d12) * inv;
                float v = (d00 * d12 - d01 * d02) * inv;
                // ⚠️ 严禁使用大相对容差（如 0.02）：15m 宽赛道三角形上 2% = 30cm > 探针距离，
                // 会把大面积正常外边界误杀成虚线和空白（2026-12-28 Imola 实证）。
                if (u >= -1e-4f && v >= -1e-4f && (u + v) <= 1.0f + 1e-4f) {
                    return 1;
                }
            }
            return 0;
        }
    }
    return 0;
}

static int grid_point_near_main(const spatial_grid_t *g, const tri_vec_t *tris,
                                float px, float py, float pz) {
    int32_t gx = (int32_t) floorf(px / SPATIAL_CELL_M);
    int32_t gz = (int32_t) floorf(pz / SPATIAL_CELL_M);
    uint32_t h = hash_2i(gx, gz) & g->bucket_mask;
    for (uint32_t step = 0; step <= g->bucket_mask; step++) {
        uint32_t idx = (h + step) & g->bucket_mask;
        const grid_bucket_t *b = &g->buckets[idx];
        if (!b->used) return 0;
        if (b->gx == gx && b->gz == gz) {
            for (uint32_t ni = b->head; ni != UINT32_MAX; ni = g->nodes[ni].next) {
                const world_tri_t *t = &tris->data[g->nodes[ni].tri_idx];
                if (px < t->min_x - 0.5f || px > t->max_x + 0.5f) continue;
                if (pz < t->min_z - 0.5f || pz > t->max_z + 0.5f) continue;
                if (py < t->min_y - SEAM_Y_TOL_M || py > t->max_y + SEAM_Y_TOL_M) continue;

                float ax = t->a.x, az = t->a.z;
                float v0x = t->c.x - ax, v0z = t->c.z - az;
                float v1x = t->b.x - ax, v1z = t->b.z - az;
                float v2x = px - ax,     v2z = pz - az;
                float d00 = v0x * v0x + v0z * v0z;
                float d01 = v0x * v1x + v0z * v1z;
                float d02 = v0x * v2x + v0z * v2z;
                float d11 = v1x * v1x + v1z * v1z;
                float d12 = v1x * v2x + v1z * v2z;
                float denom = d00 * d11 - d01 * d01;
                if (fabsf(denom) < 1e-8f) continue;
                float inv = 1.0f / denom;
                float u = (d11 * d02 - d01 * d12) * inv;
                float v = (d00 * d12 - d01 * d02) * inv;
                if (u >= -0.05f && v >= -0.05f && (u + v) <= 1.05f) {
                    return 1;
                }
            }
            return 0;
        }
    }
    return 0;
}

static inline int probe_outward_hit(const spatial_grid_t *grid, const tri_vec_t *all_tris,
                                    float sx, float sy, float sz,
                                    float nx, float nz,
                                    float d_near, float d_far,
                                    uint32_t skip_tri_idx) {
    if (grid_point_in_any_tri(grid, all_tris,
                              sx + nx * d_near, sy, sz + nz * d_near,
                              skip_tri_idx)) {
        return 1;
    }
    return grid_point_in_any_tri(grid, all_tris,
                                 sx + nx * d_far, sy, sz + nz * d_far,
                                 skip_tri_idx);
}

// ── 单网格 2cm 量化顶点焊接哈希表 + 边计数哈希表 ──
typedef struct {
    int32_t qx, qy, qz;
    uint32_t welded_id;
    uint8_t used;
} weld_entry_t;

typedef struct {
    uint64_t key; // ((uint64_t)min_v << 32) | max_v
    uint32_t u, w, opp;
    uint32_t global_tri_idx;
    uint32_t count;
    uint8_t used;
} edge_entry_t;

static inline uint32_t hash_3i(int32_t a, int32_t b, int32_t c) {
    uint64_t h = (uint32_t) a * 73856093u ^ (uint32_t) b * 19349663u ^ (uint32_t) c * 83492791u;
    h ^= h >> 16;
    h *= 0x85ebca6bu;
    h ^= h >> 13;
    return (uint32_t) h;
}

static inline uint32_t hash_u64(uint64_t x) {
    x ^= x >> 33;
    x *= 0xff51afd7ed558ccdULL;
    x ^= x >> 33;
    return (uint32_t) x;
}

typedef struct {
    vec3_t *wverts;
    uint32_t nb_verts;
    uint32_t *indices; // 统一展开为 32-bit 三角形索引 (nb_tris * 3)
    uint32_t nb_tris;
} extracted_mesh_t;

typedef struct {
    const vec3_t *wverts;         // 借用自所属 extracted_mesh_t（生命周期由 raw_meshes 统一管理）
    uint32_t nb_verts;
    uint32_t *indices;            // 仅含本连通分量的三角形索引 (nb_tris * 3)
    uint32_t nb_tris;
    float area_xz;
    uint32_t base_global_tri_idx; // 本分量首三角形在 all_tris 中的全局下标
    uint8_t kept;
} mesh_comp_t;

typedef struct {
    mesh_comp_t *data;
    uint32_t count;
    uint32_t cap;
} comp_vec_t;

static int comp_vec_push(comp_vec_t *v, const mesh_comp_t *c) {
    if (v->count >= v->cap) {
        uint32_t ncap = v->cap ? v->cap * 2 : 16;
        mesh_comp_t *nd = (mesh_comp_t *) realloc(v->data, (size_t) ncap * sizeof(mesh_comp_t));
        if (!nd) return 0;
        v->data = nd;
        v->cap = ncap;
    }
    v->data[v->count++] = *c;
    return 1;
}

static uint32_t uf_find(uint32_t *parent, uint32_t x) {
    while (parent[x] != x) {
        parent[x] = parent[parent[x]];
        x = parent[x];
    }
    return x;
}

static void uf_union(uint32_t *parent, uint32_t a, uint32_t b) {
    uint32_t ra = uf_find(parent, a);
    uint32_t rb = uf_find(parent, b);
    if (ra != rb) parent[rb] = ra;
}

static void split_mesh_into_components(const extracted_mesh_t *m, comp_vec_t *out_comps) {
    if (!m || m->nb_verts == 0 || m->nb_tris == 0) return;

    uint32_t wcap = 1024;
    while (wcap < m->nb_verts * 2 && wcap < (1u << 20)) wcap <<= 1;
    uint32_t wmask = wcap - 1;
    weld_entry_t *wtab = (weld_entry_t *) calloc(wcap, sizeof(weld_entry_t));
    uint32_t *remap = (uint32_t *) malloc((size_t) m->nb_verts * sizeof(uint32_t));
    if (!wtab || !remap) {
        free(wtab);
        free(remap);
        return;
    }

    uint32_t unique_verts = 0;
    for (uint32_t i = 0; i < m->nb_verts; i++) {
        vec3_t p = m->wverts[i];
        int32_t qx = (int32_t) lrintf(p.x / WELD_QUANT_M);
        int32_t qy = (int32_t) lrintf(p.y / WELD_QUANT_M);
        int32_t qz = (int32_t) lrintf(p.z / WELD_QUANT_M);
        uint32_t h = hash_3i(qx, qy, qz) & wmask;
        uint32_t id = 0;
        for (uint32_t step = 0; step <= wmask; step++) {
            weld_entry_t *e = &wtab[(h + step) & wmask];
            if (!e->used) {
                e->used = 1;
                e->qx = qx;
                e->qy = qy;
                e->qz = qz;
                id = unique_verts++;
                e->welded_id = id;
                break;
            }
            if (e->qx == qx && e->qy == qy && e->qz == qz) {
                id = e->welded_id;
                break;
            }
        }
        remap[i] = id;
    }
    free(wtab);

    if (unique_verts == 0) {
        free(remap);
        return;
    }

    uint32_t *uf_parent = (uint32_t *) malloc((size_t) unique_verts * sizeof(uint32_t));
    uint32_t *root_to_cid = (uint32_t *) malloc((size_t) unique_verts * sizeof(uint32_t));
    if (!uf_parent || !root_to_cid) {
        free(remap);
        free(uf_parent);
        free(root_to_cid);
        return;
    }
    for (uint32_t i = 0; i < unique_verts; i++) {
        uf_parent[i] = i;
        root_to_cid[i] = UINT32_MAX;
    }

    for (uint32_t ti = 0; ti < m->nb_tris; ti++) {
        uint32_t a = remap[m->indices[ti * 3 + 0]];
        uint32_t b = remap[m->indices[ti * 3 + 1]];
        uint32_t c = remap[m->indices[ti * 3 + 2]];
        uf_union(uf_parent, a, b);
        uf_union(uf_parent, b, c);
    }

    uint32_t *tri_cid = (uint32_t *) malloc((size_t) m->nb_tris * sizeof(uint32_t));
    if (!tri_cid) {
        free(remap);
        free(uf_parent);
        free(root_to_cid);
        return;
    }

    uint32_t num_c = 0;
    for (uint32_t ti = 0; ti < m->nb_tris; ti++) {
        uint32_t r = uf_find(uf_parent, remap[m->indices[ti * 3 + 0]]);
        if (root_to_cid[r] == UINT32_MAX) {
            root_to_cid[r] = num_c++;
        }
        tri_cid[ti] = root_to_cid[r];
    }
    free(remap);
    free(uf_parent);
    free(root_to_cid);

    uint32_t *counts = (uint32_t *) calloc(num_c, sizeof(uint32_t));
    float *areas = (float *) calloc(num_c, sizeof(float));
    uint32_t *cursors = (uint32_t *) calloc(num_c, sizeof(uint32_t));
    uint32_t **idx_arrs = (uint32_t **) calloc(num_c, sizeof(uint32_t *));
    if (!counts || !areas || !cursors || !idx_arrs) {
        free(tri_cid);
        free(counts);
        free(areas);
        free(cursors);
        free(idx_arrs);
        return;
    }

    for (uint32_t ti = 0; ti < m->nb_tris; ti++) {
        uint32_t cid = tri_cid[ti];
        counts[cid]++;
        vec3_t a = m->wverts[m->indices[ti * 3 + 0]];
        vec3_t b = m->wverts[m->indices[ti * 3 + 1]];
        vec3_t c = m->wverts[m->indices[ti * 3 + 2]];
        areas[cid] += 0.5f * fabsf((b.x - a.x) * (c.z - a.z) - (c.x - a.x) * (b.z - a.z));
    }

    int alloc_ok = 1;
    for (uint32_t c = 0; c < num_c; c++) {
        idx_arrs[c] = (uint32_t *) malloc((size_t) counts[c] * 3 * sizeof(uint32_t));
        if (!idx_arrs[c]) {
            alloc_ok = 0;
            break;
        }
    }
    if (!alloc_ok) {
        for (uint32_t c = 0; c < num_c; c++) free(idx_arrs[c]);
        free(tri_cid);
        free(counts);
        free(areas);
        free(cursors);
        free(idx_arrs);
        return;
    }

    for (uint32_t ti = 0; ti < m->nb_tris; ti++) {
        uint32_t cid = tri_cid[ti];
        uint32_t pos = cursors[cid]++;
        idx_arrs[cid][pos * 3 + 0] = m->indices[ti * 3 + 0];
        idx_arrs[cid][pos * 3 + 1] = m->indices[ti * 3 + 1];
        idx_arrs[cid][pos * 3 + 2] = m->indices[ti * 3 + 2];
    }

    for (uint32_t c = 0; c < num_c; c++) {
        mesh_comp_t mc;
        memset(&mc, 0, sizeof(mc));
        mc.wverts = m->wverts;
        mc.nb_verts = m->nb_verts;
        mc.indices = idx_arrs[c];
        mc.nb_tris = counts[c];
        mc.area_xz = areas[c];
        if (!comp_vec_push(out_comps, &mc)) {
            free(idx_arrs[c]);
        }
    }

    free(tri_cid);
    free(counts);
    free(areas);
    free(cursors);
    free(idx_arrs);
}

static void extract_outer_segments_for_mesh(
    const mesh_comp_t *m,
    const spatial_grid_t *grid,
    const tri_vec_t *all_tris,
    seg_vec_t *out_segs,
    uint32_t *io_raw_boundary,
    uint32_t *io_culled_subsegs,
    uint32_t *io_culled_xbars,
    uint32_t *io_culled_stems) {
    if (m->nb_verts == 0 || m->nb_tris == 0) return;

    // 1. 2cm 坐标量化焊接（消除 UV 接缝导致的内部重复顶点）
    uint32_t wcap = 1024;
    while (wcap < m->nb_verts * 2 && wcap < (1u << 20)) wcap <<= 1;
    uint32_t wmask = wcap - 1;
    weld_entry_t *wtab = (weld_entry_t *) calloc(wcap, sizeof(weld_entry_t));
    vec3_t *wpos = (vec3_t *) malloc((size_t) m->nb_verts * sizeof(vec3_t));
    uint32_t *remap = (uint32_t *) malloc((size_t) m->nb_verts * sizeof(uint32_t));
    if (!wtab || !wpos || !remap) {
        free(wtab);
        free(wpos);
        free(remap);
        return;
    }

    uint32_t unique_verts = 0;
    for (uint32_t i = 0; i < m->nb_verts; i++) {
        vec3_t p = m->wverts[i];
        int32_t qx = (int32_t) lrintf(p.x / WELD_QUANT_M);
        int32_t qy = (int32_t) lrintf(p.y / WELD_QUANT_M);
        int32_t qz = (int32_t) lrintf(p.z / WELD_QUANT_M);
        uint32_t h = hash_3i(qx, qy, qz) & wmask;
        uint32_t id = 0;
        for (uint32_t step = 0; step <= wmask; step++) {
            weld_entry_t *e = &wtab[(h + step) & wmask];
            if (!e->used) {
                e->used = 1;
                e->qx = qx;
                e->qy = qy;
                e->qz = qz;
                id = unique_verts++;
                e->welded_id = id;
                wpos[id] = p;
                break;
            }
            if (e->qx == qx && e->qy == qy && e->qz == qz) {
                id = e->welded_id;
                break;
            }
        }
        remap[i] = id;
    }
    free(wtab);

    // 2. 统计每条无向边被三角形引用的次数
    uint32_t ecap = 2048;
    while (ecap < m->nb_tris * 4 && ecap < (1u << 21)) ecap <<= 1;
    uint32_t emask = ecap - 1;
    edge_entry_t *etab = (edge_entry_t *) calloc(ecap, sizeof(edge_entry_t));
    if (!etab) {
        free(wpos);
        free(remap);
        return;
    }

    for (uint32_t ti = 0; ti < m->nb_tris; ti++) {
        uint32_t a = remap[m->indices[ti * 3 + 0]];
        uint32_t b = remap[m->indices[ti * 3 + 1]];
        uint32_t c = remap[m->indices[ti * 3 + 2]];
        if (a == b || b == c || c == a) continue;
        const uint32_t pairs[3][3] = { { a, b, c }, { b, c, a }, { c, a, b } };
        for (int k = 0; k < 3; k++) {
            uint32_t u = pairs[k][0], w = pairs[k][1], opp = pairs[k][2];
            uint32_t lo = u < w ? u : w;
            uint32_t hi = u < w ? w : u;
            uint64_t key = ((uint64_t) lo << 32) | hi;
            uint32_t h = hash_u64(key) & emask;
            for (uint32_t step = 0; step <= emask; step++) {
                edge_entry_t *e = &etab[(h + step) & emask];
                if (!e->used) {
                    e->used = 1;
                    e->key = key;
                    e->u = u;
                    e->w = w;
                    e->opp = opp;
                    e->global_tri_idx = m->base_global_tri_idx + ti;
                    e->count = 1;
                    break;
                }
                if (e->key == key) {
                    e->count++;
                    break;
                }
            }
        }
    }
    free(remap);

    // 3. 过滤 count == 1 的开放边，按 1.0m 细分剔除内部接缝，合并连续保留子段
    for (uint32_t ei = 0; ei < ecap; ei++) {
        const edge_entry_t *e = &etab[ei];
        if (!e->used || e->count != 1) continue;
        (*io_raw_boundary)++;

        vec3_t pa = wpos[e->u];
        vec3_t pb = wpos[e->w];
        vec3_t pc = wpos[e->opp];
        float ex = pb.x - pa.x;
        float ez = pb.z - pa.z;
        float elen = hypotf(ex, ez);
        if (elen < 0.05f) continue;

        // 计算 XZ 外法向（背离三角形第三顶点 pc）
        float tx = ex / elen;
        float tz = ez / elen;
        float nx = -tz;
        float nz = tx;
        float mx = (pa.x + pb.x) * 0.5f;
        float mz = (pa.z + pb.z) * 0.5f;
        if ((pc.x - mx) * nx + (pc.z - mz) * nz > 0.0f) {
            nx = -nx;
            nz = -nz;
        }
        float in_x = -nx;
        float in_z = -nz;

        // 清理原版路肩网格漏面导致的 V 形缺口竖杠（<0.75m 短边，近端点外探命中 TrackMaterial）
        if (elen < STEM_MAX_LEN_M) {
            float q1x = pa.x + (pb.x - pa.x) * 0.18f;
            float q1y = pa.y + (pb.y - pa.y) * 0.18f;
            float q1z = pa.z + (pb.z - pa.z) * 0.18f;
            float q2x = pa.x + (pb.x - pa.x) * 0.82f;
            float q2y = pa.y + (pb.y - pa.y) * 0.82f;
            float q2z = pa.z + (pb.z - pa.z) * 0.82f;
            if (probe_outward_hit(grid, all_tris, q1x, q1y, q1z, nx, nz,
                                  SEAM_PROBE_NEAR_M, 0.35f, e->global_tri_idx) ||
                probe_outward_hit(grid, all_tris, q2x, q2y, q2z, nx, nz,
                                  SEAM_PROBE_NEAR_M, 0.35f, e->global_tri_idx)) {
                (*io_culled_stems)++;
                continue;
            }
        }

        // 沿所属三角形平面计算向内偏移 RIBBON_WIDTH_M 时的真实路面高差，贴合弯道横坡
        float in_dy = 0.0f;
        {
            float e1x = pb.x - pa.x, e1y = pb.y - pa.y, e1z = pb.z - pa.z;
            float e2x = pc.x - pa.x, e2y = pc.y - pa.y, e2z = pc.z - pa.z;
            float fnx = e1y * e2z - e1z * e2y;
            float fny = e1z * e2x - e1x * e2z;
            float fnz = e1x * e2y - e1y * e2x;
            if (fabsf(fny) > 1e-4f) {
                float dy = -(fnx * (in_x * RIBBON_WIDTH_M) + fnz * (in_z * RIBBON_WIDTH_M)) / fny;
                if (dy > 0.08f) dy = 0.08f;
                if (dy < -0.08f) dy = -0.08f;
                in_dy = dy;
            }
        }

        int nseg = (int) ceilf(elen / SEAM_SUBDIV_M);
        if (nseg < 1) nseg = 1;
        if (nseg > 64) nseg = 64;

        int run_start = -1;
        for (int s = 0; s <= nseg; s++) {
            int keep = 0;
            if (s < nseg) {
                float tm = ((float) s + 0.5f) / (float) nseg;
                float sx = pa.x + (pb.x - pa.x) * tm;
                float sy = pa.y + (pb.y - pa.y) * tm;
                float sz = pa.z + (pb.z - pa.z) * tm;
                if (probe_outward_hit(grid, all_tris, sx, sy, sz, nx, nz,
                                      SEAM_PROBE_NEAR_M, SEAM_PROBE_FAR_M,
                                      e->global_tri_idx)) {
                    (*io_culled_subsegs)++;
                } else {
                    // 切向双侧桥接探测：若沿边 ±35cm 外探双侧均命中 TrackMaterial，
                    // 说明中点仅是穿过了相邻合法路肩网格的 <70cm 漏面缺口（T 字形横杠）
                    int hit_prev = probe_outward_hit(grid, all_tris,
                                                     sx - tx * SEAM_TANGENT_BRIDGE_M, sy,
                                                     sz - tz * SEAM_TANGENT_BRIDGE_M,
                                                     nx, nz,
                                                     SEAM_PROBE_NEAR_M, SEAM_PROBE_FAR_M,
                                                     e->global_tri_idx);
                    int hit_next = hit_prev ? probe_outward_hit(grid, all_tris,
                                                                sx + tx * SEAM_TANGENT_BRIDGE_M, sy,
                                                                sz + tz * SEAM_TANGENT_BRIDGE_M,
                                                                nx, nz,
                                                                SEAM_PROBE_NEAR_M, SEAM_PROBE_FAR_M,
                                                                e->global_tri_idx) : 0;
                    if (hit_prev && hit_next) {
                        (*io_culled_subsegs)++;
                        (*io_culled_xbars)++;
                    } else {
                        keep = 1;
                    }
                }
            }

            if (keep && run_start < 0) {
                run_start = s;
            } else if (!keep && run_start >= 0) {
                float t0 = (float) run_start / (float) nseg;
                float t1 = (float) s / (float) nseg;
                ribbon_seg_t seg;
                seg.p0.x = pa.x + (pb.x - pa.x) * t0;
                seg.p0.y = pa.y + (pb.y - pa.y) * t0;
                seg.p0.z = pa.z + (pb.z - pa.z) * t0;
                seg.p1.x = pa.x + (pb.x - pa.x) * t1;
                seg.p1.y = pa.y + (pb.y - pa.y) * t1;
                seg.p1.z = pa.z + (pb.z - pa.z) * t1;
                seg.in_x = in_x;
                seg.in_z = in_z;
                seg.in_dy = in_dy;
                seg_vec_push(out_segs, &seg);
                run_start = -1;
            }
        }
    }

    free(etab);
    free(wpos);
}

// ── 开放端点自动桥接（补齐原版漏面缺口与路肩端头 0.1~1.6m 小断口）──
typedef struct {
    float dist;
    uint32_t ea;
    uint32_t eb;
} bridge_pair_t;

static int cmp_bridge_pair(const void *a, const void *b) {
    float da = ((const bridge_pair_t *) a)->dist;
    float db = ((const bridge_pair_t *) b)->dist;
    return (da < db) ? -1 : (da > db ? 1 : 0);
}

static uint32_t bridge_small_open_gaps(seg_vec_t *segs) {
    uint32_t n_segs = segs->count;
    if (n_segs < 2) return 0;

    uint32_t n_eps = n_segs * 2;
    const float cell_sz = 2.0f;
    spatial_grid_t ep_grid;
    if (!grid_init(&ep_grid, n_eps)) return 0;

    for (uint32_t ei = 0; ei < n_eps; ei++) {
        const ribbon_seg_t *s = &segs->data[ei >> 1];
        vec3_t p = (ei & 1u) ? s->p1 : s->p0;
        int32_t gx = (int32_t) floorf(p.x / cell_sz);
        int32_t gz = (int32_t) floorf(p.z / cell_sz);
        grid_insert(&ep_grid, gx, gz, ei);
    }

    uint32_t *open_eps = (uint32_t *) malloc((size_t) n_eps * sizeof(uint32_t));
    if (!open_eps) {
        grid_free(&ep_grid);
        return 0;
    }

    uint32_t open_cnt = 0;
    for (uint32_t ei = 0; ei < n_eps; ei++) {
        uint32_t si = ei >> 1;
        const ribbon_seg_t *s = &segs->data[si];
        vec3_t p = (ei & 1u) ? s->p1 : s->p0;
        int32_t gx = (int32_t) floorf(p.x / cell_sz);
        int32_t gz = (int32_t) floorf(p.z / cell_sz);
        int closed = 0;
        for (int32_t dx = -1; dx <= 1 && !closed; dx++) {
            for (int32_t dz = -1; dz <= 1 && !closed; dz++) {
                uint32_t h = hash_2i(gx + dx, gz + dz) & ep_grid.bucket_mask;
                for (uint32_t step = 0; step <= ep_grid.bucket_mask; step++) {
                    const grid_bucket_t *b = &ep_grid.buckets[(h + step) & ep_grid.bucket_mask];
                    if (!b->used) break;
                    if (b->gx == gx + dx && b->gz == gz + dz) {
                        for (uint32_t ni = b->head; ni != UINT32_MAX; ni = ep_grid.nodes[ni].next) {
                            uint32_t oi = ep_grid.nodes[ni].tri_idx;
                            if ((oi >> 1) == si) continue;
                            const ribbon_seg_t *os = &segs->data[oi >> 1];
                            vec3_t op = (oi & 1u) ? os->p1 : os->p0;
                            if (fabsf(op.y - p.y) > 0.5f) continue;
                            if (hypotf(op.x - p.x, op.z - p.z) <= GAP_CLOSE_TOL_M) {
                                closed = 1;
                                break;
                            }
                        }
                        break;
                    }
                }
            }
        }
        if (!closed) {
            open_eps[open_cnt++] = ei;
        }
    }
    grid_free(&ep_grid);

    if (open_cnt < 2) {
        free(open_eps);
        return 0;
    }

    // 仅对开放端点集合（通常全图仅 4~40 个）匹配最近小断口
    uint32_t pair_cap = 64;
    uint32_t pair_cnt = 0;
    bridge_pair_t *pairs = (bridge_pair_t *) malloc((size_t) pair_cap * sizeof(bridge_pair_t));
    if (!pairs) {
        free(open_eps);
        return 0;
    }

    for (uint32_t i = 0; i < open_cnt; i++) {
        uint32_t ea = open_eps[i];
        const ribbon_seg_t *sa = &segs->data[ea >> 1];
        vec3_t pa = (ea & 1u) ? sa->p1 : sa->p0;
        for (uint32_t j = i + 1; j < open_cnt; j++) {
            uint32_t eb = open_eps[j];
            if ((ea >> 1) == (eb >> 1)) continue;
            const ribbon_seg_t *sb = &segs->data[eb >> 1];
            vec3_t pb = (eb & 1u) ? sb->p1 : sb->p0;
            if (fabsf(pa.y - pb.y) > 0.5f) continue;
            float d = hypotf(pb.x - pa.x, pb.z - pa.z);
            if (d < 0.05f || d > GAP_BRIDGE_MAX_M) continue;
            float dot_in = sa->in_x * sb->in_x + sa->in_z * sb->in_z;
            // <=0.65m 允许路肩端头 90° 拐角 (dot≈0) 与漏面共线缺口 (dot≈1)；
            // >0.65m 仅桥接同向共线缺口 (dot>=0.2)，绝不跨过相对两侧边 (dot≈-1)。
            float min_dot = (d <= GAP_BRIDGE_CORNER_M) ? -0.35f : 0.20f;
            if (dot_in < min_dot) continue;
            if (pair_cnt >= pair_cap) {
                uint32_t ncap = pair_cap * 2;
                bridge_pair_t *np = (bridge_pair_t *) realloc(pairs, (size_t) ncap * sizeof(bridge_pair_t));
                if (!np) break;
                pairs = np;
                pair_cap = ncap;
            }
            pairs[pair_cnt].dist = d;
            pairs[pair_cnt].ea = i;
            pairs[pair_cnt].eb = j;
            pair_cnt++;
        }
    }

    uint32_t bridged = 0;
    if (pair_cnt > 0) {
        qsort(pairs, pair_cnt, sizeof(bridge_pair_t), cmp_bridge_pair);
        uint8_t *used = (uint8_t *) calloc(open_cnt, sizeof(uint8_t));
        if (used) {
            for (uint32_t k = 0; k < pair_cnt; k++) {
                uint32_t ia = pairs[k].ea;
                uint32_t ib = pairs[k].eb;
                if (used[ia] || used[ib]) continue;
                used[ia] = 1;
                used[ib] = 1;

                uint32_t ea = open_eps[ia];
                uint32_t eb = open_eps[ib];
                // 注意：seg_vec_push 可能 realloc segs->data，先拷贝两端点数据再 push
                ribbon_seg_t sa = segs->data[ea >> 1];
                ribbon_seg_t sb = segs->data[eb >> 1];
                vec3_t pa = (ea & 1u) ? sa.p1 : sa.p0;
                vec3_t pb = (eb & 1u) ? sb.p1 : sb.p0;
                float bx = pb.x - pa.x;
                float bz = pb.z - pa.z;
                float bl = hypotf(bx, bz);
                if (bl < 1e-4f) continue;

                float in_x = -bz / bl;
                float in_z = bx / bl;
                float avg_x = sa.in_x + sb.in_x;
                float avg_z = sa.in_z + sb.in_z;
                if (in_x * avg_x + in_z * avg_z < 0.0f) {
                    in_x = -in_x;
                    in_z = -in_z;
                }

                ribbon_seg_t bseg;
                bseg.p0 = pa;
                bseg.p1 = pb;
                bseg.in_x = in_x;
                bseg.in_z = in_z;
                bseg.in_dy = 0.5f * (sa.in_dy + sb.in_dy);
                if (seg_vec_push(segs, &bseg)) {
                    bridged++;
                }
            }
            free(used);
        }
    }

    free(pairs);
    free(open_eps);
    return bridged;
}

// ── 全局 Hook 状态 ──
static track_limits_hook_config_t g_config = {0};
static void *g_start_stub = NULL;
static void *g_start_orig = NULL;
static void *g_fixed_stub = NULL;
static void *g_fixed_orig = NULL;
static void *g_destroy_stub = NULL;
static void *g_destroy_orig = NULL;
static uintptr_t g_find_collider_addr = 0;
static volatile int g_hooks_installed = 0;

// 运行时唯一事实源：install 期仅取初值，此后运行时只读 g_active（绝不写 || g_config）。
static atomic_int g_active = 0;
static atomic_int g_dirty = 0;

// 当前赛道实例与蓝带叠加物体句柄（仅在 Unity 主线程读写）
static void *g_mwm_instance = NULL;
static int g_overlay_built = 0;
static int g_overlay_build_failed = 0;
static uint32_t g_go_handle = 0;
static uint32_t g_mesh_handle = 0;
static uint32_t g_mat_handle = 0;

static int64_t now_ms(void) {
    struct timespec ts;
    clock_gettime(CLOCK_MONOTONIC, &ts);
    return (int64_t) ts.tv_sec * 1000LL + ts.tv_nsec / 1000000LL;
}

static void destroy_overlay_on_unity_main(void) {
    void *exc = NULL;
    if (g_go_handle != 0 && g_u.state == 1) {
        void *go = g_u.gchandle_get_target(g_go_handle);
        if (go && g_u.mi_obj_destroy) {
            void *args[1] = { go };
            g_u.runtime_invoke(g_u.mi_obj_destroy, NULL, args, &exc);
        }
        g_u.gchandle_free(g_go_handle);
        g_go_handle = 0;
    }
    if (g_mesh_handle != 0 && g_u.state == 1) {
        void *mesh = g_u.gchandle_get_target(g_mesh_handle);
        if (mesh && g_u.mi_obj_destroy) {
            void *args[1] = { mesh };
            g_u.runtime_invoke(g_u.mi_obj_destroy, NULL, args, &exc);
        }
        g_u.gchandle_free(g_mesh_handle);
        g_mesh_handle = 0;
    }
    if (g_mat_handle != 0 && g_u.state == 1) {
        void *mat = g_u.gchandle_get_target(g_mat_handle);
        if (mat && g_u.mi_obj_destroy) {
            void *args[1] = { mat };
            g_u.runtime_invoke(g_u.mi_obj_destroy, NULL, args, &exc);
        }
        g_u.gchandle_free(g_mat_handle);
        g_mat_handle = 0;
    }
    g_overlay_built = 0;
    g_overlay_build_failed = 0;
}

static void set_overlay_active_on_unity_main(int active) {
    if (g_go_handle == 0 || g_u.state != 1) return;
    void *go = g_u.gchandle_get_target(g_go_handle);
    if (!go) return;
    uint8_t val = active ? 1 : 0;
    void *args[1] = { &val };
    void *exc = NULL;
    g_u.runtime_invoke(g_u.mi_go_set_active, go, args, &exc);
    if (exc) {
        LOGW("track_limits: SetActive(%d) threw exc=%p", active, exc);
    } else {
        LOGI("track_limits: overlay SetActive(%d)", active);
    }
}

static int read_collider_world_mesh(void *collider, extracted_mesh_t *out) {
    memset(out, 0, sizeof(*out));
    if (!collider) return 0;

    // 确认是 MeshCollider（跳过非 MeshCollider 避免越界）
    if (g_u.object_get_class(collider) != g_u.cls_mesh_collider) {
        return 0;
    }

    // UnityEngine.Object.m_CachedPtr (+0x10) -> C++ MeshCollider*
    void *native_col = *(void **) ((uintptr_t) collider + OFF_UNITY_OBJ_CACHED_PTR);
    if (!native_col) return 0;

    // C++ Collider::m_Shape (+0x48) -> physx::PxShape* (NpShape*)
    void *px_shape = *(void **) ((uintptr_t) native_col + OFF_NATIVE_COLLIDER_PX_SHAPE);
    if (!px_shape) return 0;

    void **shape_vt = *(void ***) px_shape;
    if (!shape_vt) return 0;

    typedef uint8_t (*get_tri_geom_fn_t)(void *shape, px_tri_mesh_geom_t *geom);
    get_tri_geom_fn_t get_tri_geom =
        (get_tri_geom_fn_t) shape_vt[VT_PX_SHAPE_GET_TRI_MESH_GEOM / sizeof(void *)];
    if (!get_tri_geom) return 0;

    px_tri_mesh_geom_t geom;
    memset(&geom, 0, sizeof(geom));
    geom.type = 5; // PxGeometryType::eTRIANGLEMESH
    if (!get_tri_geom(px_shape, &geom) || !geom.triangle_mesh) {
        return 0;
    }

    void *tri_mesh = geom.triangle_mesh;
    void **tri_vt = *(void ***) tri_mesh;
    if (!tri_vt) return 0;

    typedef uint32_t (*get_u32_fn_t)(void *);
    typedef const void *(*get_ptr_fn_t)(void *);
    uint32_t nb_verts = ((get_u32_fn_t) tri_vt[VT_PX_TRI_MESH_GET_NB_VERTS / sizeof(void *)])(tri_mesh);
    const float *verts = (const float *) ((get_ptr_fn_t) tri_vt[VT_PX_TRI_MESH_GET_VERTS / sizeof(void *)])(tri_mesh);
    uint32_t nb_tris = ((get_u32_fn_t) tri_vt[VT_PX_TRI_MESH_GET_NB_TRIS / sizeof(void *)])(tri_mesh);
    const void *tris = ((get_ptr_fn_t) tri_vt[VT_PX_TRI_MESH_GET_TRIS / sizeof(void *)])(tri_mesh);
    uint8_t flags = *(const uint8_t *) ((uintptr_t) tri_mesh + OFF_PX_TRI_MESH_FLAGS);
    int is_16bit = (flags & 0x02u) != 0;

    if (!verts || !tris || nb_verts < 3 || nb_verts > 500000 || nb_tris == 0 || nb_tris > 1000000) {
        return 0;
    }

    // 经 Transform.localToWorldMatrix 变换到世界坐标（每 MeshCollider 仅反射 1 次）
    void *exc = NULL;
    void *tf = g_u.runtime_invoke(g_u.mi_comp_get_transform, collider, NULL, &exc);
    if (!tf || exc) return 0;

    void *boxed_mat = g_u.runtime_invoke(g_u.mi_tf_get_l2w, tf, NULL, &exc);
    if (!boxed_mat || exc) return 0;

    const float *m = (const float *) g_u.object_unbox(boxed_mat);
    if (!m) return 0;

    vec3_t *wverts = (vec3_t *) malloc((size_t) nb_verts * sizeof(vec3_t));
    uint32_t *indices = (uint32_t *) malloc((size_t) nb_tris * 3 * sizeof(uint32_t));
    if (!wverts || !indices) {
        free(wverts);
        free(indices);
        return 0;
    }

    // Unity Matrix4x4 列主序：m[0..3]=col0, m[4..7]=col1, m[8..11]=col2, m[12..15]=col3
    for (uint32_t i = 0; i < nb_verts; i++) {
        float lx = verts[i * 3 + 0];
        float ly = verts[i * 3 + 1];
        float lz = verts[i * 3 + 2];
        wverts[i].x = m[0] * lx + m[4] * ly + m[8]  * lz + m[12];
        wverts[i].y = m[1] * lx + m[5] * ly + m[9]  * lz + m[13];
        wverts[i].z = m[2] * lx + m[6] * ly + m[10] * lz + m[14];
    }

    uint32_t valid_tris = 0;
    if (is_16bit) {
        const uint16_t *t16 = (const uint16_t *) tris;
        for (uint32_t i = 0; i < nb_tris; i++) {
            uint32_t i0 = t16[i * 3 + 0];
            uint32_t i1 = t16[i * 3 + 1];
            uint32_t i2 = t16[i * 3 + 2];
            if (i0 < nb_verts && i1 < nb_verts && i2 < nb_verts) {
                indices[valid_tris * 3 + 0] = i0;
                indices[valid_tris * 3 + 1] = i1;
                indices[valid_tris * 3 + 2] = i2;
                valid_tris++;
            }
        }
    } else {
        const uint32_t *t32 = (const uint32_t *) tris;
        for (uint32_t i = 0; i < nb_tris; i++) {
            uint32_t i0 = t32[i * 3 + 0];
            uint32_t i1 = t32[i * 3 + 1];
            uint32_t i2 = t32[i * 3 + 2];
            if (i0 < nb_verts && i1 < nb_verts && i2 < nb_verts) {
                indices[valid_tris * 3 + 0] = i0;
                indices[valid_tris * 3 + 1] = i1;
                indices[valid_tris * 3 + 2] = i2;
                valid_tris++;
            }
        }
    }

    if (valid_tris == 0) {
        free(wverts);
        free(indices);
        return 0;
    }

    out->wverts = wverts;
    out->nb_verts = nb_verts;
    out->indices = indices;
    out->nb_tris = valid_tris;
    return 1;
}

static void *find_line_shader(const char **out_name) {
    static const char *const kCandidates[] = {
        "Sprites/Default",
        "UI/Default",
        "Legacy Shaders/Particles/Alpha Blended",
        "Mobile/Particles/Alpha Blended",
    };
    for (size_t i = 0; i < sizeof(kCandidates) / sizeof(kCandidates[0]); i++) {
        void *s = g_u.string_new(kCandidates[i]);
        if (!s) continue;
        void *args[1] = { s };
        void *exc = NULL;
        void *shader = g_u.runtime_invoke(g_u.mi_shader_find, NULL, args, &exc);
        if (shader && !exc) {
            if (out_name) *out_name = kCandidates[i];
            return shader;
        }
    }
    return NULL;
}

static int build_overlay_on_unity_main(void *mwm) {
    if (!mwm || !ensure_unity_api()) return 0;

    int64_t t0 = now_ms();

    // 读 multithreadWheelManager.trackColliderIds (NativeArray<int> @ 0x188)
    const int32_t *id_buf = *(const int32_t *const *) ((uintptr_t) mwm + OFF_MWM_TRACK_COLLIDER_IDS);
    int32_t id_len = *(const int32_t *) ((uintptr_t) mwm + OFF_MWM_TRACK_COLLIDER_IDS + 8);
    if (!id_buf || id_len <= 0 || id_len > 256) {
        LOGW("track_limits: trackColliderIds empty or invalid (buf=%p len=%d)",
             (const void *) id_buf, id_len);
        return 0;
    }

    typedef void *(*find_collider_fn_t)(void *mwm, int32_t id, void *method_info);
    find_collider_fn_t find_collider = (find_collider_fn_t) g_find_collider_addr;

    extracted_mesh_t *meshes = (extracted_mesh_t *) calloc((size_t) id_len, sizeof(extracted_mesh_t));
    if (!meshes) return 0;

    int mesh_count = 0;
    uint32_t total_verts = 0;
    comp_vec_t comps = {0};

    for (int32_t i = 0; i < id_len; i++) {
        void *col = find_collider(mwm, id_buf[i], NULL);
        if (!col) continue;
        extracted_mesh_t m;
        if (!read_collider_world_mesh(col, &m)) continue;
        meshes[mesh_count] = m;
        split_mesh_into_components(&meshes[mesh_count], &comps);
        total_verts += m.nb_verts;
        mesh_count++;
    }

    if (mesh_count == 0 || comps.count == 0) {
        LOGW("track_limits: no readable PhysX MeshCollider extracted (ids=%d)", id_len);
        for (uint32_t c = 0; c < comps.count; c++) free(comps.data[c].indices);
        free(comps.data);
        for (int i = 0; i < mesh_count; i++) {
            free(meshes[i].wverts);
            free(meshes[i].indices);
        }
        free(meshes);
        return 0;
    }

    // 选出 XZ 面积最大分量作为主赛道，过滤与主赛道完全隔离的逃生道/孤立车库块与退化碎片
    uint32_t main_idx = 0;
    for (uint32_t c = 1; c < comps.count; c++) {
        if (comps.data[c].area_xz > comps.data[main_idx].area_xz) {
            main_idx = c;
        }
    }
    comps.data[main_idx].kept = 1;

    tri_vec_t main_tris = {0};
    {
        const mesh_comp_t *mc = &comps.data[main_idx];
        for (uint32_t ti = 0; ti < mc->nb_tris; ti++) {
            vec3_t a = mc->wverts[mc->indices[ti * 3 + 0]];
            vec3_t b = mc->wverts[mc->indices[ti * 3 + 1]];
            vec3_t c = mc->wverts[mc->indices[ti * 3 + 2]];
            world_tri_t wt;
            wt.a = a;
            wt.b = b;
            wt.c = c;
            wt.min_x = fminf(a.x, fminf(b.x, c.x));
            wt.max_x = fmaxf(a.x, fmaxf(b.x, c.x));
            wt.min_y = fminf(a.y, fminf(b.y, c.y));
            wt.max_y = fmaxf(a.y, fmaxf(b.y, c.y));
            wt.min_z = fminf(a.z, fminf(b.z, c.z));
            wt.max_z = fmaxf(a.z, fmaxf(b.z, c.z));
            if (!tri_vec_push(&main_tris, &wt)) break;
        }
    }

    spatial_grid_t main_grid;
    int have_main_grid = (main_tris.count > 0) && grid_init(&main_grid, main_tris.count);
    if (have_main_grid) {
        for (uint32_t ti = 0; ti < main_tris.count; ti++) {
            const world_tri_t *wt = &main_tris.data[ti];
            int32_t x0 = (int32_t) floorf(wt->min_x / SPATIAL_CELL_M);
            int32_t x1 = (int32_t) floorf(wt->max_x / SPATIAL_CELL_M);
            int32_t z0 = (int32_t) floorf(wt->min_z / SPATIAL_CELL_M);
            int32_t z1 = (int32_t) floorf(wt->max_z / SPATIAL_CELL_M);
            if (x1 - x0 > 64) x1 = x0 + 64;
            if (z1 - z0 > 64) z1 = z0 + 64;
            for (int32_t gx = x0; gx <= x1; gx++) {
                for (int32_t gz = z0; gz <= z1; gz++) {
                    grid_insert(&main_grid, gx, gz, ti);
                }
            }
        }
    }

    int kept_comp_count = 1;
    int dropped_comp_count = 0;
    for (uint32_t c = 0; c < comps.count; c++) {
        if (c == main_idx) continue;
        mesh_comp_t *mc = &comps.data[c];
        if (mc->nb_tris < COMP_MIN_TRIS || mc->area_xz < COMP_MIN_AREA_M2) {
            dropped_comp_count++;
            continue;
        }
        if (!have_main_grid) {
            mc->kept = 1;
            kept_comp_count++;
            continue;
        }
        uint8_t *tested = (uint8_t *) calloc(mc->nb_verts, sizeof(uint8_t));
        int touches = 0;
        for (uint32_t ti = 0; ti < mc->nb_tris && !touches; ti++) {
            for (int k = 0; k < 3; k++) {
                uint32_t vi = mc->indices[ti * 3 + k];
                if (tested && tested[vi]) continue;
                if (tested) tested[vi] = 1;
                vec3_t p = mc->wverts[vi];
                if (grid_point_near_main(&main_grid, &main_tris, p.x, p.y, p.z)) {
                    touches = 1;
                    break;
                }
            }
        }
        free(tested);
        if (touches) {
            mc->kept = 1;
            kept_comp_count++;
        } else {
            dropped_comp_count++;
        }
    }
    if (have_main_grid) grid_free(&main_grid);
    free(main_tris.data);

    // 仅由保留分量构建全局三角形数组与空间网格
    tri_vec_t all_tris = {0};
    for (uint32_t c = 0; c < comps.count; c++) {
        mesh_comp_t *mc = &comps.data[c];
        if (!mc->kept) continue;
        mc->base_global_tri_idx = all_tris.count;
        for (uint32_t ti = 0; ti < mc->nb_tris; ti++) {
            vec3_t a = mc->wverts[mc->indices[ti * 3 + 0]];
            vec3_t b = mc->wverts[mc->indices[ti * 3 + 1]];
            vec3_t d = mc->wverts[mc->indices[ti * 3 + 2]];
            world_tri_t wt;
            wt.a = a;
            wt.b = b;
            wt.c = d;
            wt.min_x = fminf(a.x, fminf(b.x, d.x));
            wt.max_x = fmaxf(a.x, fmaxf(b.x, d.x));
            wt.min_y = fminf(a.y, fminf(b.y, d.y));
            wt.max_y = fmaxf(a.y, fmaxf(b.y, d.y));
            wt.min_z = fminf(a.z, fminf(b.z, d.z));
            wt.max_z = fmaxf(a.z, fmaxf(b.z, d.z));
            if (!tri_vec_push(&all_tris, &wt)) break;
        }
    }

    // 构建 2D 空间网格
    spatial_grid_t grid;
    if (all_tris.count == 0 || !grid_init(&grid, all_tris.count)) {
        for (uint32_t c = 0; c < comps.count; c++) free(comps.data[c].indices);
        free(comps.data);
        for (int i = 0; i < mesh_count; i++) {
            free(meshes[i].wverts);
            free(meshes[i].indices);
        }
        free(meshes);
        free(all_tris.data);
        return 0;
    }

    for (uint32_t ti = 0; ti < all_tris.count; ti++) {
        const world_tri_t *wt = &all_tris.data[ti];
        int32_t x0 = (int32_t) floorf(wt->min_x / SPATIAL_CELL_M);
        int32_t x1 = (int32_t) floorf(wt->max_x / SPATIAL_CELL_M);
        int32_t z0 = (int32_t) floorf(wt->min_z / SPATIAL_CELL_M);
        int32_t z1 = (int32_t) floorf(wt->max_z / SPATIAL_CELL_M);
        // 防退化超大三角形撑爆格子
        if (x1 - x0 > 64) x1 = x0 + 64;
        if (z1 - z0 > 64) z1 = z0 + 64;
        for (int32_t gx = x0; gx <= x1; gx++) {
            for (int32_t gz = z0; gz <= z1; gz++) {
                grid_insert(&grid, gx, gz, ti);
            }
        }
    }

    // 逐保留分量提取外轮廓线段并剔除内部接缝及漏面毛刺
    seg_vec_t segs = {0};
    uint32_t raw_boundary = 0;
    uint32_t culled_subsegs = 0;
    uint32_t culled_xbars = 0;
    uint32_t culled_stems = 0;
    for (uint32_t c = 0; c < comps.count; c++) {
        if (comps.data[c].kept) {
            extract_outer_segments_for_mesh(&comps.data[c], &grid, &all_tris, &segs,
                                            &raw_boundary, &culled_subsegs,
                                            &culled_xbars, &culled_stems);
        }
        free(comps.data[c].indices);
    }
    uint32_t total_comps = comps.count;
    free(comps.data);
    for (int i = 0; i < mesh_count; i++) {
        free(meshes[i].wverts);
        free(meshes[i].indices);
    }
    free(meshes);
    grid_free(&grid);
    free(all_tris.data);

    uint32_t bridged_gaps = bridge_small_open_gaps(&segs);

    if (segs.count == 0) {
        LOGW("track_limits: extracted 0 outer boundary segments");
        free(segs.data);
        return 0;
    }

    // 创建 Unity Shader + Material（纯蓝 #0088FF，不透明无光照双面）
    const char *shader_name = "?";
    void *shader = find_line_shader(&shader_name);
    if (!shader) {
        LOGE("track_limits: no compatible line shader found");
        free(segs.data);
        return 0;
    }

    void *exc = NULL;
    void *mat = g_u.object_new(g_u.cls_material);
    if (!mat) {
        free(segs.data);
        return 0;
    }
    {
        void *args[1] = { shader };
        g_u.runtime_invoke(g_u.mi_mat_ctor_shader, mat, args, &exc);
        if (exc) {
            LOGE("track_limits: Material(shader) ctor threw exc=%p", exc);
            free(segs.data);
            return 0;
        }
    }
    {
        // 高亮电光天蓝 #29E3FF (0.16, 0.89, 1.0, 1.0)
        float col[4] = { 0.16f, 0.89f, 1.0f, 1.0f };
        void *args[1] = { col };
        exc = NULL;
        g_u.runtime_invoke(g_u.mi_mat_set_color, mat, args, &exc);
    }
    if (g_u.mi_mat_set_render_queue) {
        // 排在 Racing Groove (2990) 与普通透明 (3000) 之上，确保不被路面橡胶线覆盖
        int32_t rq = 3100;
        void *args[1] = { &rq };
        exc = NULL;
        g_u.runtime_invoke(g_u.mi_mat_set_render_queue, mat, args, &exc);
    }
    if (g_u.mi_mat_set_main_tex && g_u.mi_tex2d_get_white) {
        exc = NULL;
        void *white_tex = g_u.runtime_invoke(g_u.mi_tex2d_get_white, NULL, NULL, &exc);
        if (white_tex && !exc) {
            void *args[1] = { white_tex };
            exc = NULL;
            g_u.runtime_invoke(g_u.mi_mat_set_main_tex, mat, args, &exc);
        }
    }

    // 创建静态 3D 蓝带 Mesh（每段 4 顶点 + 6 索引）
    uint32_t out_vcount = segs.count * 4;
    uint32_t out_icount = segs.count * 6;
    void *arr_verts = g_u.array_new(g_u.cls_vector3, out_vcount);
    void *arr_norms = g_u.array_new(g_u.cls_vector3, out_vcount);
    void *arr_uvs   = g_u.array_new(g_u.cls_vector2, out_vcount);
    void *arr_cols  = g_u.array_new(g_u.cls_color32, out_vcount);
    void *arr_tris  = g_u.array_new(g_u.cls_int32, out_icount);
    if (!arr_verts || !arr_norms || !arr_uvs || !arr_cols || !arr_tris) {
        LOGE("track_limits: failed to allocate managed Mesh arrays (v=%u)", out_vcount);
        free(segs.data);
        return 0;
    }

    vec3_t *dst_v = (vec3_t *) ((uintptr_t) arr_verts + IL2CPP_ARRAY_HEADER_SIZE);
    vec3_t *dst_n = (vec3_t *) ((uintptr_t) arr_norms + IL2CPP_ARRAY_HEADER_SIZE);
    vec2_t *dst_uv = (vec2_t *) ((uintptr_t) arr_uvs + IL2CPP_ARRAY_HEADER_SIZE);
    color32_t *dst_c = (color32_t *) ((uintptr_t) arr_cols + IL2CPP_ARRAY_HEADER_SIZE);
    int32_t *dst_i = (int32_t *) ((uintptr_t) arr_tris + IL2CPP_ARRAY_HEADER_SIZE);

    const color32_t white_c32 = { 255, 255, 255, 255 };
    const vec3_t up_norm = { 0.0f, 1.0f, 0.0f };
    for (uint32_t s = 0; s < segs.count; s++) {
        const ribbon_seg_t *seg = &segs.data[s];
        float dx = seg->p1.x - seg->p0.x;
        float dy = seg->p1.y - seg->p0.y;
        float dz = seg->p1.z - seg->p0.z;
        float len = sqrtf(dx * dx + dy * dy + dz * dz);
        float ext = (len > 1e-4f) ? fminf(RIBBON_END_EXT_M, len * 0.25f) : 0.0f;
        float tx = (len > 1e-4f) ? (dx / len) * ext : 0.0f;
        float ty = (len > 1e-4f) ? (dy / len) * ext : 0.0f;
        float tz = (len > 1e-4f) ? (dz / len) * ext : 0.0f;

        // 外沿（精确对齐物理赛道边界 + 1.0cm 紧贴地面）
        vec3_t q0 = { seg->p0.x - tx, seg->p0.y - ty + RIBBON_Y_OFFSET_M, seg->p0.z - tz };
        vec3_t q1 = { seg->p1.x + tx, seg->p1.y + ty + RIBBON_Y_OFFSET_M, seg->p1.z + tz };
        // 内沿（向合法赛道内侧铺开 22cm，顺应三角形真实坡度 in_dy 贴合路面）
        float ox = seg->in_x * RIBBON_WIDTH_M;
        float oz = seg->in_z * RIBBON_WIDTH_M;
        vec3_t r0 = { q0.x + ox, q0.y + seg->in_dy, q0.z + oz };
        vec3_t r1 = { q1.x + ox, q1.y + seg->in_dy, q1.z + oz };

        uint32_t vb = s * 4;
        dst_v[vb + 0] = q0;
        dst_v[vb + 1] = q1;
        dst_v[vb + 2] = r1;
        dst_v[vb + 3] = r0;

        dst_n[vb + 0] = up_norm;
        dst_n[vb + 1] = up_norm;
        dst_n[vb + 2] = up_norm;
        dst_n[vb + 3] = up_norm;

        dst_uv[vb + 0] = (vec2_t) { 0.0f, 0.0f };
        dst_uv[vb + 1] = (vec2_t) { 1.0f, 0.0f };
        dst_uv[vb + 2] = (vec2_t) { 1.0f, 1.0f };
        dst_uv[vb + 3] = (vec2_t) { 0.0f, 1.0f };

        dst_c[vb + 0] = white_c32;
        dst_c[vb + 1] = white_c32;
        dst_c[vb + 2] = white_c32;
        dst_c[vb + 3] = white_c32;

        // Unity 左手系正面朝上 (+Y)：(q1-q0).z*(r1-q0).x - (q1-q0).x*(r1-q0).z > 0
        float cross_y = (q1.z - q0.z) * (r1.x - q0.x) - (q1.x - q0.x) * (r1.z - q0.z);
        uint32_t ib = s * 6;
        if (cross_y >= 0.0f) {
            dst_i[ib + 0] = (int32_t) (vb + 0);
            dst_i[ib + 1] = (int32_t) (vb + 1);
            dst_i[ib + 2] = (int32_t) (vb + 2);
            dst_i[ib + 3] = (int32_t) (vb + 0);
            dst_i[ib + 4] = (int32_t) (vb + 2);
            dst_i[ib + 5] = (int32_t) (vb + 3);
        } else {
            dst_i[ib + 0] = (int32_t) (vb + 0);
            dst_i[ib + 1] = (int32_t) (vb + 2);
            dst_i[ib + 2] = (int32_t) (vb + 1);
            dst_i[ib + 3] = (int32_t) (vb + 0);
            dst_i[ib + 4] = (int32_t) (vb + 3);
            dst_i[ib + 5] = (int32_t) (vb + 2);
        }
    }

    uint32_t seg_count = segs.count;
    free(segs.data);

    void *mesh = g_u.object_new(g_u.cls_mesh);
    if (!mesh) return 0;
    exc = NULL;
    g_u.runtime_invoke(g_u.mi_mesh_ctor, mesh, NULL, &exc);
    if (exc) {
        LOGE("track_limits: Mesh() ctor threw exc=%p", exc);
        return 0;
    }

    if (g_u.mi_mesh_set_index_format) {
        int32_t fmt_u32 = 1; // UnityEngine.Rendering.IndexFormat.UInt32
        void *args[1] = { &fmt_u32 };
        exc = NULL;
        g_u.runtime_invoke(g_u.mi_mesh_set_index_format, mesh, args, &exc);
    }
    {
        void *args[1] = { arr_verts };
        exc = NULL;
        g_u.runtime_invoke(g_u.mi_mesh_set_vertices, mesh, args, &exc);
        if (exc) {
            LOGE("track_limits: Mesh.set_vertices threw exc=%p", exc);
            return 0;
        }
    }
    if (g_u.mi_mesh_set_normals) {
        void *args[1] = { arr_norms };
        exc = NULL;
        g_u.runtime_invoke(g_u.mi_mesh_set_normals, mesh, args, &exc);
    }
    if (g_u.mi_mesh_set_uv) {
        void *args[1] = { arr_uvs };
        exc = NULL;
        g_u.runtime_invoke(g_u.mi_mesh_set_uv, mesh, args, &exc);
    }
    if (g_u.mi_mesh_set_colors32) {
        void *args[1] = { arr_cols };
        exc = NULL;
        g_u.runtime_invoke(g_u.mi_mesh_set_colors32, mesh, args, &exc);
    }
    {
        void *args[1] = { arr_tris };
        exc = NULL;
        g_u.runtime_invoke(g_u.mi_mesh_set_triangles, mesh, args, &exc);
        if (exc) {
            LOGE("track_limits: Mesh.set_triangles threw exc=%p", exc);
            return 0;
        }
    }
    exc = NULL;
    g_u.runtime_invoke(g_u.mi_mesh_recalc_bounds, mesh, NULL, &exc);

    // 创建 GameObject("AlaTrackLimitsOverlay") 并挂载 MeshFilter + MeshRenderer
    void *go = g_u.object_new(g_u.cls_game_object);
    if (!go) return 0;
    {
        void *go_name = g_u.string_new("AlaTrackLimitsOverlay");
        void *args[1] = { go_name };
        exc = NULL;
        g_u.runtime_invoke(g_u.mi_go_ctor_name, go, args, &exc);
        if (exc) {
            LOGE("track_limits: GameObject(name) ctor threw exc=%p", exc);
            return 0;
        }
    }

    void *mf_type = g_u.type_get_object(g_u.class_get_type(g_u.cls_mesh_filter));
    void *mr_type = g_u.type_get_object(g_u.class_get_type(g_u.cls_mesh_renderer));
    void *mf = NULL, *mr = NULL;
    {
        void *args[1] = { mf_type };
        exc = NULL;
        mf = g_u.runtime_invoke(g_u.mi_go_add_component, go, args, &exc);
    }
    {
        void *args[1] = { mr_type };
        exc = NULL;
        mr = g_u.runtime_invoke(g_u.mi_go_add_component, go, args, &exc);
    }
    if (!mf || !mr) {
        LOGE("track_limits: AddComponent(MeshFilter/MeshRenderer) failed (mf=%p mr=%p)", mf, mr);
        return 0;
    }

    {
        void *args[1] = { mesh };
        exc = NULL;
        g_u.runtime_invoke(g_u.mi_mf_set_shared_mesh, mf, args, &exc);
    }
    {
        void *args[1] = { mat };
        exc = NULL;
        g_u.runtime_invoke(g_u.mi_ren_set_shared_mat, mr, args, &exc);
    }
    if (g_u.mi_ren_set_shadow_mode) {
        int32_t off = 0; // ShadowCastingMode.Off
        void *args[1] = { &off };
        exc = NULL;
        g_u.runtime_invoke(g_u.mi_ren_set_shadow_mode, mr, args, &exc);
    }
    if (g_u.mi_ren_set_recv_shadows) {
        uint8_t no = 0;
        void *args[1] = { &no };
        exc = NULL;
        g_u.runtime_invoke(g_u.mi_ren_set_recv_shadows, mr, args, &exc);
    }

    g_go_handle = g_u.gchandle_new(go, false);
    g_mesh_handle = g_u.gchandle_new(mesh, false);
    g_mat_handle = g_u.gchandle_new(mat, false);
    g_overlay_built = 1;
    g_overlay_build_failed = 0;

    int active = atomic_load_explicit(&g_active, memory_order_acquire);
    set_overlay_active_on_unity_main(active);

    int64_t elapsed = now_ms() - t0;
    LOGI("track_limits: built blue boundary mesh in %" PRId64 "ms "
         "(colliders=%d/%d comps=%d/%u drop=%d src_verts=%u src_tris=%u raw_edges=%u "
         "culled_seams=%u xbars=%u stems=%u bridges=%u ribbon_segs=%u out_verts=%u shader=%s active=%d)",
         elapsed, mesh_count, id_len, kept_comp_count, total_comps, dropped_comp_count,
         total_verts, all_tris.count, raw_boundary, culled_subsegs,
         culled_xbars, culled_stems, bridged_gaps, seg_count, out_vcount, shader_name, active);
    return 1;
}

static void sync_overlay_on_unity_main(void *mwm) {
    int active = atomic_load_explicit(&g_active, memory_order_acquire);
    if (g_overlay_built) {
        set_overlay_active_on_unity_main(active);
    } else if (active && !g_overlay_build_failed) {
        if (!build_overlay_on_unity_main(mwm)) {
            g_overlay_build_failed = 1;
        }
    }
}

// ── ShadowHook Proxies ──
static void proxy_mwm_start(void *this_ptr, void *method_info) {
    typedef void (*orig_t)(void *, void *);
    ((orig_t) g_start_orig)(this_ptr, method_info);

    // 清理可能残留的旧赛道句柄（如极少数场景复用）
    if (g_go_handle != 0 || g_mesh_handle != 0 || g_mat_handle != 0) {
        destroy_overlay_on_unity_main();
    }

    g_mwm_instance = this_ptr;
    g_overlay_built = 0;
    g_overlay_build_failed = 0;
    atomic_store_explicit(&g_dirty, 0, memory_order_release);

    // 开关开启时立即构建；关闭时 0ms 零开销跳过（待用户在赛道内热开启时再懒构建）
    if (atomic_load_explicit(&g_active, memory_order_acquire)) {
        if (!build_overlay_on_unity_main(this_ptr)) {
            g_overlay_build_failed = 1;
        }
    }
}

static void proxy_mwm_fixed_update(void *this_ptr, void *method_info) {
    // 热路径快速判断：仅 1 次原子加载，未切换开关时零额外开销
    if (__builtin_expect(
            atomic_load_explicit(&g_dirty, memory_order_acquire) != 0 &&
            this_ptr == g_mwm_instance, 0)) {
        atomic_store_explicit(&g_dirty, 0, memory_order_release);
        sync_overlay_on_unity_main(this_ptr);
    }
    typedef void (*orig_t)(void *, void *);
    ((orig_t) g_fixed_orig)(this_ptr, method_info);
}

static void proxy_mwm_on_destroy(void *this_ptr, void *method_info) {
    if (this_ptr == g_mwm_instance) {
        destroy_overlay_on_unity_main();
        g_mwm_instance = NULL;
        atomic_store_explicit(&g_dirty, 0, memory_order_release);
    }
    typedef void (*orig_t)(void *, void *);
    ((orig_t) g_destroy_orig)(this_ptr, method_info);
}

// ── 对外接口 ──
bool track_limits_install_hooks(const track_limits_hook_config_t *config) {
    if (config) {
        g_config = *config;
    }
    atomic_store_explicit(&g_active, g_config.initial_enabled ? 1 : 0, memory_order_release);

    if (g_hooks_installed) {
        atomic_store_explicit(&g_dirty, 1, memory_order_release);
        return true;
    }

    if (g_config.mwm_start_offset == 0 ||
        g_config.mwm_fixed_update_offset == 0 ||
        g_config.mwm_on_destroy_offset == 0 ||
        g_config.mwm_find_collider_offset == 0) {
        LOGE("track_limits: hook skipped due to zero offset");
        return false;
    }

    uintptr_t base = get_module_base("libil2cpp.so");
    if (base == 0) {
        LOGE("track_limits: failed to locate libil2cpp.so base");
        return false;
    }

    g_find_collider_addr = base + g_config.mwm_find_collider_offset;

    uintptr_t t_start   = base + g_config.mwm_start_offset;
    uintptr_t t_fixed   = base + g_config.mwm_fixed_update_offset;
    uintptr_t t_destroy = base + g_config.mwm_on_destroy_offset;

    g_start_stub = shadowhook_hook_sym_addr(
        (void *) t_start, (void *) proxy_mwm_start, &g_start_orig);
    if (!g_start_stub) {
        LOGE("track_limits: hook Start failed: %d (%s)",
             shadowhook_get_errno(), shadowhook_to_errmsg(shadowhook_get_errno()));
        return false;
    }

    g_fixed_stub = shadowhook_hook_sym_addr(
        (void *) t_fixed, (void *) proxy_mwm_fixed_update, &g_fixed_orig);
    if (!g_fixed_stub) {
        LOGE("track_limits: hook FixedUpdate failed: %d (%s)",
             shadowhook_get_errno(), shadowhook_to_errmsg(shadowhook_get_errno()));
        shadowhook_unhook(g_start_stub);
        g_start_stub = NULL;
        return false;
    }

    g_destroy_stub = shadowhook_hook_sym_addr(
        (void *) t_destroy, (void *) proxy_mwm_on_destroy, &g_destroy_orig);
    if (!g_destroy_stub) {
        LOGE("track_limits: hook OnDestroy failed: %d (%s)",
             shadowhook_get_errno(), shadowhook_to_errmsg(shadowhook_get_errno()));
        shadowhook_unhook(g_fixed_stub);
        shadowhook_unhook(g_start_stub);
        g_fixed_stub = NULL;
        g_start_stub = NULL;
        return false;
    }

    crash_hook_register("multithreadWheelManager.Start", (void *) t_start);
    crash_hook_register("multithreadWheelManager.FixedUpdate", (void *) t_fixed);
    crash_hook_register("multithreadWheelManager.OnDestroy", (void *) t_destroy);

    g_hooks_installed = 1;
    LOGI("track_limits: hooks installed (initial_enabled=%d)", g_config.initial_enabled ? 1 : 0);
    return true;
}

void track_limits_uninstall_hooks(void) {
    if (!g_hooks_installed) return;
    if (g_destroy_stub) { shadowhook_unhook(g_destroy_stub); g_destroy_stub = NULL; g_destroy_orig = NULL; }
    if (g_fixed_stub)   { shadowhook_unhook(g_fixed_stub);   g_fixed_stub = NULL;   g_fixed_orig = NULL; }
    if (g_start_stub)   { shadowhook_unhook(g_start_stub);   g_start_stub = NULL;   g_start_orig = NULL; }
    g_mwm_instance = NULL;
    g_overlay_built = 0;
    g_overlay_build_failed = 0;
    atomic_store_explicit(&g_active, 0, memory_order_release);
    atomic_store_explicit(&g_dirty, 0, memory_order_release);
    g_hooks_installed = 0;
}

void track_limits_set_active(int active) {
    int nv = active ? 1 : 0;
    int prev = atomic_exchange_explicit(&g_active, nv, memory_order_acq_rel);
    atomic_store_explicit(&g_dirty, 1, memory_order_release);
    if (prev != nv) {
        LOGI("track_limits: active %d -> %d (dirty=1)", prev, nv);
    }
}
