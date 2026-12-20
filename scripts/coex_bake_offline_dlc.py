#!/usr/bin/env python3
"""Ala Mobile Pro 离线全量 DLC 内置 + 清除联网检查 + 去除 Unity 原生开屏自动化脚本。

作用于 apktool 反编译后的共存版工作目录（如 build/v8.1.0-beta2-coex-dec），执行四件事：
1. 读取原始 assets/aa/settings.json 里的 CDN catalog 地址，拉取最新远端 catalog 与全部远程
   DLC .bundle，校验字节数后内置到 assets/aa/Android/ 并改写 catalog.json 为本地 RuntimePath；
   默认清理官方底包里未被 catalog.json 引用的旧版残留 .bundle；清空 settings.json 的远端/缓存 hash。
2. 基于 Il2CppDumper 的 dump.cs 动态定位四处 RVA，对 lib/arm64-v8a/libil2cpp.so 执行原地等长修补
   （0 字节偏移变化，不影响任何既有 OffsetTable / Native Hook）：
   - CarsDLCManager.IsActiveAeroInstalled           -> 恒返回 true
   - TracksDLCManager.IsTrackDLCInstalled           -> 非空 dlcId 恒返回 true
   - DLCNotificationManager.<CheckForNewDLCs>::MoveNext -> 置 <>1__state=-1 并返回 false
   - AddressablesCatalogManager.<SynchronizeCatalogs>::MoveNext -> InitializeAsync 释放句柄后直跳成功收尾
   - IntroLogoManager.<LoadSequence>::MoveNext      -> 跳过 videoPlayer.isPlaying 等待，视频开播即显示加载条并并行加载
3. 修改 assets/bin/Data/data.unity3d：
   - globalgamemanagers 的 PlayerSettings / BuildSettings：置 hasPROVersion=True、
     m_ShowUnitySplashScreen=False、m_ShowUnitySplashLogo=False、清空 Logos，彻底跳过 Unity 原生开屏；
   - level0 的 IntroLogoManager：将 minSplashTime 从 5.0s 调整为 4.0s（对齐 4.03s 开屏视频，消除播完后罚站）。
4. 同步重写 apktool.yml 的 doNotCompress 列表，确保全部 assets（除 *.dat）维持 Stored 0%。

脚本支持幂等重跑：首次运行时会将原始 settings.json / catalog.json / libil2cpp.so / data.unity3d
备份至同级目录 <dec_dir>.orig-backup/（位于反编译目录之外，不污染 apktool 打包）。
"""

from __future__ import annotations

import argparse
import base64
import hashlib
import json
import os
import re
import shutil
import struct
import subprocess
import sys
import urllib.error
import urllib.request
from pathlib import Path
from typing import Dict, List, Optional, Tuple

import capstone
import UnityPy

RUNTIME_PATH_PREFIX = "{UnityEngine.AddressableAssets.Addressables.RuntimePath}/Android/"
USER_AGENT = "AlaMobilePro-CoexBuilder/1.0"


# ---------------------------------------------------------------------------
# 工具函数
# ---------------------------------------------------------------------------

def sha256_file(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as f:
        for chunk in iter(lambda: f.read(1024 * 1024), b""):
            h.update(chunk)
    return h.hexdigest()


def ensure_backup(src: Path, backup: Path) -> Path:
    """首次运行时备份原始文件，后续重跑始终以原始备份为基准。"""
    if not backup.exists():
        backup.parent.mkdir(parents=True, exist_ok=True)
        shutil.copy2(src, backup)
        print(f"  [backup] {src.name} -> {backup}")
    return backup


def http_get_bytes(url: str, timeout: int = 20) -> bytes:
    req = urllib.request.Request(url, headers={"User-Agent": USER_AGENT})
    with urllib.request.urlopen(req, timeout=timeout) as resp:
        return resp.read()


def http_download_file(url: str, dest: Path, expected_size: Optional[int] = None, timeout: int = 60) -> None:
    dest.parent.mkdir(parents=True, exist_ok=True)
    tmp = dest.with_suffix(dest.suffix + ".tmp")
    req = urllib.request.Request(url, headers={"User-Agent": USER_AGENT})
    downloaded = 0
    with urllib.request.urlopen(req, timeout=timeout) as resp, tmp.open("wb") as out:
        total = int(resp.headers.get("Content-Length") or 0) or (expected_size or 0)
        last_pct = -1
        while True:
            chunk = resp.read(256 * 1024)
            if not chunk:
                break
            out.write(chunk)
            downloaded += len(chunk)
            if total > 0:
                pct = int(downloaded * 100 / total)
                if pct >= last_pct + 20 or pct == 100:
                    print(f"    下载 {dest.name}: {downloaded / (1024*1024):.1f}/{total / (1024*1024):.1f} MB ({pct}%)")
                    last_pct = pct
    if expected_size is not None and downloaded != expected_size:
        tmp.unlink(missing_ok=True)
        raise RuntimeError(
            f"下载字节数校验失败 {dest.name}: 实际 {downloaded} B != catalog 声明 {expected_size} B"
        )
    os.replace(tmp, dest)


def parse_catalog_bundle_sizes(catalog: dict) -> Dict[str, int]:
    """解析 catalog.json 的 m_EntryDataString / m_ExtraDataString，返回 internalId -> m_BundleSize。"""
    entry_bytes = base64.b64decode(catalog["m_EntryDataString"])
    extra_bytes = base64.b64decode(catalog["m_ExtraDataString"])
    internal_ids = catalog["m_InternalIds"]
    n = struct.unpack_from("<I", entry_bytes, 0)[0]
    sizes: Dict[str, int] = {}
    for i in range(n):
        iid_idx, _prov, _dep, _deph, data_idx, _prim, _rt = struct.unpack_from("<7i", entry_bytes, 4 + i * 28)
        iid = internal_ids[iid_idx]
        if data_idx < 0 or not iid.endswith(".bundle"):
            continue
        p = data_idx + 1  # skip ObjectType
        alen = extra_bytes[p]
        p += 1 + alen
        tlen = extra_bytes[p]
        p += 1 + tlen
        jlen = struct.unpack_from("<I", extra_bytes, p)[0]
        p += 4
        try:
            opts = json.loads(extra_bytes[p : p + jlen].decode("utf-16-le"))
            if "m_BundleSize" in opts:
                sizes[iid] = int(opts["m_BundleSize"])
        except Exception:
            pass
    return sizes


# ---------------------------------------------------------------------------
# 1. 拉取最新 DLC、改写 catalog.json 与 settings.json、清理旧残余 bundle
# ---------------------------------------------------------------------------

def bake_dlc_and_addressables(
    dec_dir: Path,
    backup_dir: Path,
    cache_dir: Path,
    offline: bool,
    prune_unreferenced: bool,
) -> dict:
    print("\n[1/4] 同步最新 CDN DLC 并改写 Addressables 为纯本地模式...")
    aa_dir = dec_dir / "assets" / "aa"
    android_dir = aa_dir / "Android"
    settings_path = aa_dir / "settings.json"
    catalog_path = aa_dir / "catalog.json"

    orig_settings_path = ensure_backup(settings_path, backup_dir / "settings.json")
    orig_catalog_path = ensure_backup(catalog_path, backup_dir / "catalog.json")

    settings = json.loads(orig_settings_path.read_text(encoding="utf-8"))
    remote_hash_url: Optional[str] = None
    for loc in settings.get("m_CatalogLocations", []):
        if "AddressablesMainContentCatalogRemoteHash" in loc.get("m_Keys", []):
            remote_hash_url = loc.get("m_InternalId")
            break
    if not remote_hash_url or not remote_hash_url.startswith(("http://", "https://")):
        raise RuntimeError(f"未在原始 settings.json 中找到有效的远端 catalog hash URL: {remote_hash_url}")

    remote_catalog_url = re.sub(r"\.hash$", ".json", remote_hash_url)
    catalog_filename = Path(remote_catalog_url.split("?")[0]).name
    cached_hash_path = cache_dir / f"{catalog_filename}.hash"
    cached_catalog_path = cache_dir / catalog_filename
    cache_dir.mkdir(parents=True, exist_ok=True)

    # 检查 dlc_registry.json（仅用于展示当前远端已上架 DLC 列表）
    registry_url = remote_hash_url.rsplit("/Android/", 1)[0] + "/dlc_registry.json"
    registry_dlcs: List[str] = []
    if not offline:
        try:
            reg_raw = http_get_bytes(registry_url, timeout=15)
            registry_dlcs = json.loads(reg_raw.decode("utf-8")).get("dlcs", [])
            print(f"  CDN dlc_registry.json: {registry_dlcs}")
        except Exception as e:
            print(f"  [warn] 获取 dlc_registry.json 失败（不影响 catalog 内置）: {e}")

    # 拉取最新远端 catalog hash + catalog.json
    if not offline:
        remote_hash = http_get_bytes(remote_hash_url, timeout=20).decode("utf-8").strip()
        local_hash = cached_hash_path.read_text(encoding="utf-8").strip() if cached_hash_path.exists() else ""
        if remote_hash != local_hash or not cached_catalog_path.exists():
            print(f"  拉取最新远端 catalog: {remote_catalog_url} (hash={remote_hash})")
            cat_bytes = http_get_bytes(remote_catalog_url, timeout=30)
            # 校验 JSON 合法
            json.loads(cat_bytes.decode("utf-8"))
            cached_catalog_path.write_bytes(cat_bytes)
            cached_hash_path.write_text(remote_hash + "\n", encoding="utf-8")
        else:
            print(f"  远端 catalog 命中本地缓存 (hash={remote_hash})")
        catalog = json.loads(cached_catalog_path.read_text(encoding="utf-8"))
    else:
        src_cat = cached_catalog_path if cached_catalog_path.exists() else orig_catalog_path
        print(f"  [offline] 使用本地 catalog: {src_cat}")
        catalog = json.loads(src_cat.read_text(encoding="utf-8"))

    bundle_sizes = parse_catalog_bundle_sizes(catalog)
    internal_ids: List[str] = catalog["m_InternalIds"]
    remote_indices = [
        i for i, iid in enumerate(internal_ids) if iid.startswith(("http://", "https://")) and iid.endswith(".bundle")
    ]
    print(f"  检测到 {len(remote_indices)} 个远程 DLC bundle:")

    embedded_bundles = []
    for idx in remote_indices:
        url = internal_ids[idx]
        fname = Path(url.split("?")[0]).name
        expected_sz = bundle_sizes.get(url)
        cached_bundle = cache_dir / "Android" / fname
        need_download = True
        if cached_bundle.exists():
            actual_sz = cached_bundle.stat().st_size
            if expected_sz is None or actual_sz == expected_sz:
                need_download = False
                print(f"  [cache hit] {fname} ({actual_sz:,} B)")
            else:
                print(f"  [cache mismatch] {fname}: 本地 {actual_sz:,} B != 预期 {expected_sz:,} B，重新下载")
        if need_download:
            if offline:
                raise RuntimeError(f"离线模式缺少缓存文件: {cached_bundle}")
            print(f"  [download] {url}")
            http_download_file(url, cached_bundle, expected_size=expected_sz)

        dest_bundle = android_dir / fname
        shutil.copy2(cached_bundle, dest_bundle)
        internal_ids[idx] = RUNTIME_PATH_PREFIX + fname
        embedded_bundles.append((fname, dest_bundle.stat().st_size))

    # 校验不再残留任何 http/https URL
    leftover_http = [x for x in internal_ids if x.startswith(("http://", "https://"))]
    if leftover_http:
        raise RuntimeError(f"catalog.json 仍残留未处理的远程 URL: {leftover_http}")

    # 校验 catalog 中声明的所有本地 bundle 在磁盘上均真实存在
    referenced_local_bundles = set()
    missing_bundles = []
    for iid in internal_ids:
        if iid.startswith(RUNTIME_PATH_PREFIX) and iid.endswith(".bundle"):
            fname = iid[len(RUNTIME_PATH_PREFIX) :]
            referenced_local_bundles.add(fname)
            if not (android_dir / fname).exists():
                missing_bundles.append(fname)
    if missing_bundles:
        raise RuntimeError(f"assets/aa/Android 缺少 catalog 引用的 bundle: {missing_bundles}")

    # 清理官方底包里未被引用的旧残留 bundle
    pruned_bundles = []
    if prune_unreferenced:
        for f in sorted(android_dir.glob("*.bundle")):
            if f.name not in referenced_local_bundles:
                sz = f.stat().st_size
                f.unlink()
                pruned_bundles.append((f.name, sz))
                print(f"  [prune unref] 删除未引用旧包 {f.name} ({sz / (1024*1024):.2f} MB)")

    # 写回纯本地 catalog.json（紧凑 JSON 与官方一致）
    catalog_path.write_text(json.dumps(catalog, ensure_ascii=False, separators=(",", ":")), encoding="utf-8")

    # 改写 settings.json：只保留主本地 catalog，剥离 RemoteHash / CacheHash 与依赖
    main_locs = []
    for loc in settings.get("m_CatalogLocations", []):
        if "AddressablesMainContentCatalog" in loc.get("m_Keys", []):
            loc_clean = dict(loc)
            loc_clean["m_Dependencies"] = []
            main_locs.append(loc_clean)
    if len(main_locs) != 1:
        raise RuntimeError(f"settings.json 中 AddressablesMainContentCatalog 数量异常: {len(main_locs)}")
    settings["m_CatalogLocations"] = main_locs
    settings["m_DisableCatalogUpdateOnStart"] = True
    settings_path.write_text(json.dumps(settings, ensure_ascii=False, separators=(",", ":")), encoding="utf-8")

    total_added = sum(sz for _, sz in embedded_bundles)
    total_pruned = sum(sz for _, sz in pruned_bundles)
    print(
        f"  完成: 内置 {len(embedded_bundles)} 个 DLC (+{total_added/(1024*1024):.2f} MB), "
        f"清理 {len(pruned_bundles)} 个旧包 (-{total_pruned/(1024*1024):.2f} MB), "
        f"settings.json 已清空远端/缓存 hash 依赖"
    )
    return {
        "registry_dlcs": registry_dlcs,
        "embedded": embedded_bundles,
        "pruned": pruned_bundles,
        "catalog_build_hash": catalog.get("m_BuildResultHash"),
    }


# ---------------------------------------------------------------------------
# 2. 原地等长修补 libil2cpp.so（动态解析 dump.cs，0 字节漂移）
# ---------------------------------------------------------------------------

def encode_arm64_b(src_va: int, dst_va: int) -> bytes:
    diff = dst_va - src_va
    if diff % 4 != 0:
        raise ValueError(f"非 4 字节对齐跳转: 0x{src_va:x} -> 0x{dst_va:x}")
    imm26 = diff >> 2
    if not (-(1 << 25) <= imm26 < (1 << 25)):
        raise ValueError(f"跳转超出 B imm26 范围: 0x{src_va:x} -> 0x{dst_va:x}")
    insn = 0x14000000 | (imm26 & 0x03FFFFFF)
    return struct.pack("<I", insn)


def parse_elf_exec_sections(elf: bytes) -> List[Tuple[str, int, int, int]]:
    e_shoff = struct.unpack_from("<Q", elf, 40)[0]
    e_shentsize, e_shnum, e_shstrndx = struct.unpack_from("<HHH", elf, 58)
    shstr_off = struct.unpack_from("<Q", elf, e_shoff + e_shstrndx * e_shentsize + 24)[0]
    out = []
    for i in range(e_shnum):
        base = e_shoff + i * e_shentsize
        sh_name, _t, sh_flags, sh_addr, sh_off, sh_size = struct.unpack_from("<IIQQQQ", elf, base)
        end = elf.index(b"\0", shstr_off + sh_name)
        name = elf[shstr_off + sh_name : end].decode("ascii", errors="ignore")
        if sh_addr and sh_size and (sh_flags & 4):
            out.append((name, sh_addr, sh_off, sh_size))
    return out


def va_to_file_off(sections: List[Tuple[str, int, int, int]], va: int) -> int:
    for _n, addr, off, size in sections:
        if addr <= va < addr + size:
            return off + (va - addr)
    raise ValueError(f"VA 0x{va:x} 不在任何可执行节内")


def find_dump_rvas(dump_path: Path) -> Dict[str, Tuple[int, int]]:
    """从 Il2CppDumper 的 dump.cs 精确查找所需方法 (rva, next_rva_hint)。"""
    targets = {
        "IsActiveAeroInstalled": (re.compile(r"^CarsDLCManager$"), re.compile(r"bool IsActiveAeroInstalled\(\)")),
        "IsTrackDLCInstalled": (re.compile(r"^TracksDLCManager$"), re.compile(r"bool IsTrackDLCInstalled\(string ")),
        "CheckForNewDLCs_MoveNext": (
            re.compile(r"^DLCNotificationManager\.<CheckForNewDLCs>d__\d+$"),
            re.compile(r"bool MoveNext\(\)"),
        ),
        "SynchronizeCatalogs_MoveNext": (
            re.compile(r"^AddressablesCatalogManager\.<SynchronizeCatalogs>d__\d+$"),
            re.compile(r"bool MoveNext\(\)"),
        ),
        "CheckForCatalogUpdates": (
            re.compile(r"^Addressables$"),
            re.compile(r"CheckForCatalogUpdates\(bool "),
        ),
        "IntroLoadSequence_MoveNext": (
            re.compile(r"^IntroLogoManager\.<LoadSequence>d__\d+$"),
            re.compile(r"bool MoveNext\(\)"),
        ),
        "IntroLogoManager_Start": (
            re.compile(r"^IntroLogoManager$"),
            re.compile(r"void Start\(\)"),
        ),
        "VideoPlayer_Prepare": (
            re.compile(r"^VideoPlayer$"),
            re.compile(r"void Prepare\(\)"),
        ),
        "AudioSource_Play": (
            re.compile(r"^AudioSource$"),
            re.compile(r"void Play\(\)"),
        ),
        "VideoPlayer_get_isPlaying": (
            re.compile(r"^VideoPlayer$"),
            re.compile(r"bool get_isPlaying\(\)"),
        ),
        "VideoPlayer_get_isPrepared": (
            re.compile(r"^VideoPlayer$"),
            re.compile(r"bool get_isPrepared\(\)"),
        ),
    }

    all_rvas: List[int] = []
    found: Dict[str, int] = {}
    cur_cls = ""
    pending_rva: Optional[int] = None
    cls_re = re.compile(
        r"^(?:public|private|internal|protected|)\s*(?:sealed |abstract |static |partial |)?(?:class|struct|enum)\s+([\w.<>]+)"
    )
    rva_re = re.compile(r"^\s*//\s*RVA:\s*0x([0-9A-Fa-f]+)")

    with dump_path.open("r", encoding="utf-8", errors="replace") as f:
        for line in f:
            m = cls_re.match(line)
            if m:
                cur_cls = m.group(1)
                pending_rva = None
                continue
            m = rva_re.match(line)
            if m:
                pending_rva = int(m.group(1), 16)
                all_rvas.append(pending_rva)
                continue
            s = line.strip()
            if pending_rva is not None and s and not s.startswith("["):
                for key, (c_re, m_re) in targets.items():
                    if key not in found and c_re.match(cur_cls) and m_re.search(s):
                        found[key] = pending_rva
                pending_rva = None

    missing = [k for k in targets if k not in found]
    if missing:
        raise RuntimeError(f"dump.cs ({dump_path}) 未找到目标方法: {missing}")

    all_rvas = sorted(set(all_rvas))
    import bisect

    result: Dict[str, Tuple[int, int]] = {}
    for k, rva in found.items():
        pos = bisect.bisect_right(all_rvas, rva)
        nxt = all_rvas[pos] if pos < len(all_rvas) else rva + 0x1000
        result[k] = (rva, min(nxt, rva + 0x2000))
    return result


def patch_libil2cpp(dec_dir: Path, backup_dir: Path, dump_path: Path) -> List[dict]:
    print(f"\n[2/4] 原地修补 libil2cpp.so（依据 {dump_path}）...")
    so_path = dec_dir / "lib" / "arm64-v8a" / "libil2cpp.so"
    orig_so_path = ensure_backup(so_path, backup_dir / "libil2cpp.so")

    elf = bytearray(orig_so_path.read_bytes())
    orig_len = len(elf)
    sections = parse_elf_exec_sections(bytes(elf))
    rvas = find_dump_rvas(dump_path)
    md = capstone.Cs(capstone.CS_ARCH_ARM64, capstone.CS_MODE_ARM)

    def disasm_window(start_va: int, end_va: int):
        off = va_to_file_off(sections, start_va)
        return list(md.disasm_lite(bytes(elf[off : off + (end_va - start_va)]), start_va))

    patches: List[dict] = []

    def apply_patch(name: str, va: int, raw: bytes, desc: str) -> None:
        off = va_to_file_off(sections, va)
        before = bytes(elf[off : off + len(raw)])
        elf[off : off + len(raw)] = raw
        after_insns = [f"{m} {o}".strip() for _a, _s, m, o in md.disasm_lite(raw, va)]
        before_insns = [f"{m} {o}".strip() for _a, _s, m, o in md.disasm_lite(before, va)]
        patches.append({"name": name, "va": hex(va), "off": hex(off), "before": before_insns, "after": after_insns})
        print(f"  [patch] {name} @ VA 0x{va:x} (off 0x{off:x}): {desc}")
        print(f"          before: {'; '.join(before_insns)}")
        print(f"          after : {'; '.join(after_insns)}")

    # Patch 1: CarsDLCManager.IsActiveAeroInstalled -> mov w0, #1; ret
    va1, _ = rvas["IsActiveAeroInstalled"]
    apply_patch(
        "CarsDLCManager.IsActiveAeroInstalled",
        va1,
        struct.pack("<II", 0x52800020, 0xD65F03C0),
        "恒返回 true（跳过 PlayerPrefs 检查）",
    )

    # Patch 2: TracksDLCManager.IsTrackDLCInstalled -> 保留 IsNullOrWhiteSpace，非空分支直接 mov w0, #1; b epilogue
    va2, end2 = rvas["IsTrackDLCInstalled"]
    ins2 = disasm_window(va2, end2)
    non_empty_va: Optional[int] = None
    epilogue_va: Optional[int] = None
    for idx, (a, _sz, mnem, op) in enumerate(ins2):
        if mnem == "tbz" and op.startswith("w0, #0,"):
            non_empty_va = int(op.split(",")[-1].strip().lstrip("#"), 16)
        if mnem == "ret" and idx >= 1 and ins2[idx - 1][2] in ("ldp", "ldr"):
            epilogue_va = ins2[idx - 1][0]
            break
    if non_empty_va is None or epilogue_va is None or not (va2 < non_empty_va < epilogue_va < end2):
        raise RuntimeError(
            f"TracksDLCManager.IsTrackDLCInstalled 结构未命中: va=0x{va2:x}, non_empty={non_empty_va}, epilogue={epilogue_va}"
        )
    apply_patch(
        "TracksDLCManager.IsTrackDLCInstalled",
        non_empty_va,
        struct.pack("<I", 0x52800020) + encode_arm64_b(non_empty_va + 4, epilogue_va),
        f"保留空串防护，非空 dlcId 恒返回 true（跳至 0x{epilogue_va:x}）",
    )

    # Patch 3: DLCNotificationManager.<CheckForNewDLCs>::MoveNext -> state=-1; return false
    va3, _ = rvas["CheckForNewDLCs_MoveNext"]
    apply_patch(
        "DLCNotificationManager.<CheckForNewDLCs>::MoveNext",
        va3,
        struct.pack("<IIII", 0x12800008, 0xB9001008, 0x2A1F03E0, 0xD65F03C0),
        "立即置 <>1__state=-1 并返回 false（彻底消除 dlc_registry.json 请求）",
    )

    # Patch 4: AddressablesCatalogManager.<SynchronizeCatalogs>::MoveNext
    # 在 InitializeAsync 释放句柄与 cbz x19 检查之后，单条指令 b 跳转至“无更新成功收尾块”
    va4, end4 = rvas["SynchronizeCatalogs_MoveNext"]
    check_cat_va, _ = rvas["CheckForCatalogUpdates"]
    ins4 = disasm_window(va4, end4)

    bl_check_idx: Optional[int] = None
    for idx, (a, _sz, mnem, op) in enumerate(ins4):
        if mnem == "bl":
            try:
                if int(op.lstrip("#"), 16) == check_cat_va:
                    bl_check_idx = idx
                    break
            except ValueError:
                pass
    if bl_check_idx is None:
        raise RuntimeError(f"SynchronizeCatalogs::MoveNext 中未找到 bl CheckForCatalogUpdates (0x{check_cat_va:x})")

    patch_va4: Optional[int] = None
    for idx in range(bl_check_idx - 1, max(0, bl_check_idx - 30), -1):
        a, _sz, mnem, op = ins4[idx]
        if mnem == "cbz" and op.startswith("x19,"):
            patch_va4 = ins4[idx + 1][0]
            break
    if patch_va4 is None:
        raise RuntimeError("SynchronizeCatalogs::MoveNext 中未在 CheckForCatalogUpdates 前定位到 cbz x19")

    # 定位无更新成功收尾块：mov w8, #0x3f800000 + mov w10, #0x100 + mov w0, wzr，再回溯至 adrp x8 (写 x19+0x28 status)
    finish_va: Optional[int] = None
    for idx in range(bl_check_idx, len(ins4) - 6):
        if ins4[idx][2] == "mov" and "#0x3f800000" in ins4[idx][3]:
            window_text = " | ".join(f"{ins4[j][2]} {ins4[j][3]}" for j in range(idx, min(len(ins4), idx + 8)))
            if "#0x100" in window_text and "mov w0, wzr" in window_text:
                # 往前找给 x19+0x28 赋值的 adrp 起点（约 6 条指令前）
                for back in range(idx - 1, max(bl_check_idx, idx - 12), -1):
                    if ins4[back][2] == "adrp" and ins4[back][3].startswith("x8,"):
                        finish_va = ins4[back][0]
                        break
                if finish_va is not None:
                    break
    if finish_va is None:
        raise RuntimeError("SynchronizeCatalogs::MoveNext 中未定位到成功收尾块 (1.0f / 0x100 / w0=0)")

    apply_patch(
        "AddressablesCatalogManager.<SynchronizeCatalogs>::MoveNext",
        patch_va4,
        encode_arm64_b(patch_va4, finish_va),
        f"InitializeAsync 释放句柄后直跳成功收尾 0x{finish_va:x}（跳过 CheckForCatalogUpdates / UpdateCatalogs）",
    )

    # Patch 5: IntroLogoManager.<LoadSequence>::MoveNext
    # 将 `bl VideoPlayer::get_isPlaying` 紧邻的 `tbz w0, #0, <after_video>` 改为无条件 `b <after_video>`，
    # 视频刚开播同一帧立即激活 spinnerLogo + 加载条并开始并行加载 DLC 与主场景。
    va5, end5 = rvas["IntroLoadSequence_MoveNext"]
    is_playing_va, _ = rvas["VideoPlayer_get_isPlaying"]
    ins5 = disasm_window(va5, end5)
    patch_va5: Optional[int] = None
    after_video_va: Optional[int] = None
    for idx, (a, _sz, mnem, op) in enumerate(ins5[:-1]):
        if mnem == "bl":
            try:
                if int(op.lstrip("#"), 16) == is_playing_va:
                    nxt_a, _nsz, nxt_m, nxt_op = ins5[idx + 1]
                    if nxt_m == "tbz" and nxt_op.startswith("w0, #0,"):
                        patch_va5 = nxt_a
                        after_video_va = int(nxt_op.split(",")[-1].strip().lstrip("#"), 16)
                        break
            except ValueError:
                pass
    if patch_va5 is None or after_video_va is None:
        raise RuntimeError(
            f"IntroLogoManager.<LoadSequence>::MoveNext 中未定位到 bl get_isPlaying (0x{is_playing_va:x}) + tbz w0"
        )
    apply_patch(
        "IntroLogoManager.<LoadSequence>::MoveNext (skip isPlaying wait)",
        patch_va5,
        encode_arm64_b(patch_va5, after_video_va),
        f"视频开播即跳至 0x{after_video_va:x}（加载条立即出现并与视频并行加载）",
    )

    # Patch 6: IntroLogoManager.Start -> fader.alpha = 0.0f（消除进场景时的全屏黑幕）
    va6, end6 = rvas["IntroLogoManager_Start"]
    ins6 = disasm_window(va6, end6)
    fader_alpha_va: Optional[int] = None
    for a, _sz, mnem, op in ins6:
        if mnem == "fmov" and op.startswith("s3, #1.0"):
            fader_alpha_va = a
            break
    if fader_alpha_va is None:
        raise RuntimeError(f"IntroLogoManager.Start (0x{va6:x}) 中未找到 fmov s3, #1.0")
    apply_patch(
        "IntroLogoManager.Start (clear initial black fader)",
        fader_alpha_va,
        struct.pack("<I", 0x1E2703E3),  # fmov s3, wzr
        "进场景黑幕 fader.alpha 置 0.0f（消除开场黑屏遮挡）",
    )

    # Patch 7: IntroLogoManager.<LoadSequence>::MoveNext State 0 -> State 2
    # level0 的 Unity VideoPlayer 已禁用（由模块原生硬件 SurfaceView 独立合成层零卡顿直出），
    # 因此 State 0 直接跳过 videoPlayer.Prepare() + Fade(1->0)，直跳 State 2 触发 introSound.Play()
    # 并紧接着命中 Patch 5 立即激活加载条、0.00s 满速并行加载 DLC 与主场景。
    prep_va, _ = rvas["VideoPlayer_Prepare"]
    audio_play_va, _ = rvas["AudioSource_Play"]
    bl_prep_idx: Optional[int] = None
    bl_audio_idx: Optional[int] = None
    for idx, (a, _sz, mnem, op) in enumerate(ins5):
        if mnem == "bl":
            try:
                tgt = int(op.lstrip("#"), 16)
                if tgt == prep_va and bl_prep_idx is None:
                    bl_prep_idx = idx
                elif tgt == audio_play_va and bl_audio_idx is None:
                    bl_audio_idx = idx
            except ValueError:
                pass
    state0_skip_va: Optional[int] = None
    if bl_prep_idx is not None:
        for idx in range(bl_prep_idx - 1, max(0, bl_prep_idx - 8), -1):
            if ins5[idx][2] == "cbz" and ins5[idx][3].startswith("x20,"):
                state0_skip_va = ins5[idx + 1][0]
                break
    state2_play_va: Optional[int] = None
    if bl_audio_idx is not None:
        for idx in range(bl_audio_idx - 1, max(0, bl_audio_idx - 6), -1):
            if ins5[idx][2] == "ldr" and ins5[idx][3].startswith("x0, [x20, #0x48]"):
                state2_play_va = ins5[idx][0]
                break
    if state0_skip_va is None or state2_play_va is None or not (state0_skip_va < state2_play_va):
        raise RuntimeError(
            f"IntroLogoManager.<LoadSequence>::MoveNext State0/State2 边界未命中: {state0_skip_va}, {state2_play_va}"
        )
    apply_patch(
        "IntroLogoManager.<LoadSequence>::MoveNext (skip Unity Prepare+FadeIn)",
        state0_skip_va,
        encode_arm64_b(state0_skip_va, state2_play_va),
        f"开屏视频交由原生硬件层播放，第 0 帧直跳 0x{state2_play_va:x} 零延迟并行加载",
    )

    assert len(elf) == orig_len, f"libil2cpp.so 长度变化: {orig_len} -> {len(elf)}"
    so_path.write_bytes(bytes(elf))
    print(f"  完成: libil2cpp.so 原地修补 7 处，大小严格不变 ({orig_len:,} B)")
    return patches


# ---------------------------------------------------------------------------
# 3. 去除 Unity 原生开屏 (assets/bin/Data/data.unity3d)
# ---------------------------------------------------------------------------

def _find_intro_timing_offsets(sf) -> Tuple[object, bytearray, int, int, int, Tuple[float, float, float]]:
    """在 level0 中定位 IntroLogoManager MonoBehaviour 及其 (fadeIn, fadeOut, minSplashTime) 字节偏移。"""
    lvl0 = sf.files["level0"]
    scripts: Dict[Tuple[str, int], str] = {}
    for fname, af in sf.files.items():
        if hasattr(af, "objects"):
            for pid, obj in af.objects.items():
                if obj.type.name == "MonoScript":
                    try:
                        scripts[(fname, pid)] = obj.read_typetree().get("m_ClassName", "")
                    except Exception:
                        pass
    ext_map = {0: "level0"}
    for i, e in enumerate(lvl0.externals, 1):
        ext_map[i] = e.path.split("/")[-1]

    for pid, obj in lvl0.objects.items():
        if obj.type.name != "MonoBehaviour":
            continue
        raw = bytearray(obj.get_raw_data())
        if len(raw) < 40:
            continue
        fid, spid = struct.unpack_from("<iq", raw, 16)
        if scripts.get((ext_map.get(fid, ""), spid)) != "IntroLogoManager":
            continue
        nlen = struct.unpack_from("<I", raw, 28)[0]
        p = 32 + ((nlen + 3) & ~3)
        for m in re.finditer(rb"[A-Za-z0-9_]{4,40}", bytes(raw[p:])):
            off = p + m.start()
            s = m.group(0)
            if off >= 12 and struct.unpack_from("<I", raw, off - 4)[0] == len(s):
                end_s = off + ((len(s) + 3) & ~3)
                if end_s + 4 <= len(raw):
                    fade_in_off = off - 12
                    fade_out_off = off - 8
                    fade_in, fade_out = struct.unpack_from("<ff", raw, fade_in_off)
                    min_splash = struct.unpack_from("<f", raw, end_s)[0]
                    if 0.0 <= min_splash <= 30.0 and 0.0 <= fade_in <= 10.0 and 0.0 <= fade_out <= 10.0:
                        return obj, raw, fade_in_off, fade_out_off, end_s, (fade_in, fade_out, min_splash)
    raise RuntimeError("level0 中未定位到 IntroLogoManager 时序字段")


def patch_unity_splash(
    dec_dir: Path,
    backup_dir: Path,
    keep_cvi_logo: bool,
    min_splash_time: float,
    white_boot_bg: bool = True,
) -> dict:
    print("\n[3/4] 去除 Unity 原生开屏、禁用开机存储权限弹窗、关闭加载转圈并配置纯白冷启衔接...")
    data_path = dec_dir / "assets" / "bin" / "Data" / "data.unity3d"
    orig_data_path = ensure_backup(data_path, backup_dir / "data.unity3d")

    env = UnityPy.load(str(orig_data_path))
    sf = list(env.files.values())[0]
    ggm = sf.files["globalgamemanagers"]
    orig_file_count = len(sf.files)

    ps_obj = None
    bs_obj = None
    for obj in ggm.objects.values():
        if obj.type.name == "PlayerSettings":
            ps_obj = obj
        elif obj.type.name == "BuildSettings":
            bs_obj = obj
    if ps_obj is None or bs_obj is None:
        raise RuntimeError("globalgamemanagers 中缺少 PlayerSettings 或 BuildSettings")

    ps_tree = ps_obj.read_typetree()
    bs_tree = bs_obj.read_typetree()

    if keep_cvi_logo:
        # 仅隐藏 Made with Unity Logo，保留自定义 logo（m_FileID != 1）
        kept = [item for item in ps_tree.get("m_SplashScreenLogos", []) if item.get("logo", {}).get("m_FileID") != 1]
        ps_tree["m_ShowUnitySplashScreen"] = True
        ps_tree["m_ShowUnitySplashLogo"] = False
        ps_tree["m_SplashScreenLogos"] = kept
    else:
        ps_tree["m_ShowUnitySplashScreen"] = False
        ps_tree["m_ShowUnitySplashLogo"] = False
        ps_tree["m_SplashScreenLogos"] = []

    # 彻底关闭 level0 加载期正中央一闪而过的 Android 原生小转圈 (2=Small -> -1=DontShow)
    old_indicator = ps_tree.get("androidShowActivityIndicatorOnLoading")
    ps_tree["androidShowActivityIndicatorOnLoading"] = -1
    if white_boot_bg:
        ps_tree["m_SplashScreenBackgroundColor"] = {"r": 1.0, "g": 1.0, "b": 1.0, "a": 1.0}

    bs_tree["hasPROVersion"] = True
    ps_obj.save_typetree(ps_tree)
    bs_obj.save_typetree(bs_tree)

    # 仅禁用 level0（开屏场景）里的这一个 VideoPlayer 组件实例（不影响游戏内其他任何场景），
    # 避免 Unity 主线程额外启动两套硬件解码器，改由模块原生硬件 SurfaceView 独立合成层零卡顿播放
    lvl0 = sf.files["level0"]
    vp_disabled = 0
    for obj in lvl0.objects.values():
        if obj.type.name == "VideoPlayer":
            vp_tree = obj.read_typetree()
            vp_tree["m_Enabled"] = 0
            vp_tree["m_PlayOnAwake"] = False
            obj.save_typetree(vp_tree)
            vp_disabled += 1
    assert vp_disabled == 1, f"level0 VideoPlayer 数量异常: {vp_disabled}"

    # 修改 level0 IntroLogoManager: fadeIn=0.0s, fadeOut=0.15s, minSplashTime=min_splash_time
    intro_obj, intro_raw, fi_off, fo_off, ms_off, (old_fi, old_fo, old_ms) = _find_intro_timing_offsets(sf)
    target_fi = 0.0
    target_fo = 0.15
    struct.pack_into("<f", intro_raw, fi_off, target_fi)
    struct.pack_into("<f", intro_raw, fo_off, target_fo)
    struct.pack_into("<f", intro_raw, ms_off, min_splash_time)
    intro_obj.set_raw_data(bytes(intro_raw))

    out_bytes = sf.save(packer="original")
    data_path.write_bytes(out_bytes)

    # 禁用 boot.config 中导致每次冷启拉起 GrantPermissionsActivity 白吞 ~2.23s 黑屏的强制 SD 卡权限请求
    boot_cfg_path = dec_dir / "assets" / "bin" / "Data" / "boot.config"
    if boot_cfg_path.exists():
        ensure_backup(boot_cfg_path, backup_dir / "boot.config")
        btxt = boot_cfg_path.read_text(encoding="utf-8")
        btxt_new = re.sub(
            r"(?m)^android-force-sdcard-permission\s*=\s*1\s*$",
            "android-force-sdcard-permission=0",
            btxt,
        )
        if btxt_new != btxt:
            boot_cfg_path.write_text(btxt_new, encoding="utf-8")
            print("  [boot.config] android-force-sdcard-permission: 1 -> 0 (消除冷启权限弹窗 2.23s 阻塞)")
        assert "android-force-sdcard-permission=0" in boot_cfg_path.read_text(encoding="utf-8")

    # 配置启动窗口纯白底色（与白底开屏无缝衔接，同时保留无图纯白 static splash 遮住未绘制前的黑色 SurfaceView）
    colors_path = dec_dir / "res" / "values" / "colors.xml"
    styles_path = dec_dir / "res" / "values" / "styles.xml"
    manifest_path = dec_dir / "AndroidManifest.xml"
    if white_boot_bg:
        if colors_path.exists():
            ensure_backup(colors_path, backup_dir / "colors.xml")
            ctxt = colors_path.read_text(encoding="utf-8")
            ctxt_new = re.sub(
                r'(<color\s+name="staticSplashScreenBackgroundColor">)(#[0-9a-fA-F]{6,8})(</color>)',
                r"\1#ffffffff\3",
                ctxt,
            )
            if ctxt_new != ctxt:
                colors_path.write_text(ctxt_new, encoding="utf-8")
                print("  [res] staticSplashScreenBackgroundColor -> #ffffffff")
        if styles_path.exists():
            ensure_backup(styles_path, backup_dir / "styles.xml")
            stxt = styles_path.read_text(encoding="utf-8")
            stxt_new = re.sub(
                r'(<style\s+name="UnityThemeSelector"\s+parent="@style/BaseUnityTheme">\s*<item\s+name="android:windowBackground">)[^<]+(</item>)',
                r"\1@color/staticSplashScreenBackgroundColor\2",
                stxt,
            )
            if stxt_new != stxt:
                styles_path.write_text(stxt_new, encoding="utf-8")
                print("  [res] UnityThemeSelector windowBackground -> @color/staticSplashScreenBackgroundColor")
        if manifest_path.exists():
            mtxt = manifest_path.read_text(encoding="utf-8")
            # 1) 保持 unity.splash-enable=true，让无图纯白 com.unity3d.player.a.f 盖住 SurfaceView 首帧前的黑色
            mtxt_new = re.sub(
                r'(<meta-data\s+android:name="unity\.splash-enable"\s+android:value=")(?:false|true)(")',
                r"\1true\2",
                mtxt,
            )
            # 2) NPatchSplashActivity 使用 @style/UnityThemeSelector（fast-path 纯白 StartingWindow；缓存重建时代码会自设深色根布局）
            mtxt_new = re.sub(
                r'(<activity\b[^>]*android:name="top\.nkbe\.npatch\.metaloader\.NPatchSplashActivity"[^>]*android:theme=")[^"]+(")',
                r"\1@style/UnityThemeSelector\2",
                mtxt_new,
            )
            # 3) UnityPlayerActivity 显式指定 @style/UnityThemeSelector
            def _ensure_unity_theme(m: re.Match) -> str:
                tag = m.group(0)
                if 'android:theme="' in tag:
                    return re.sub(r'android:theme="[^"]+"', 'android:theme="@style/UnityThemeSelector"', tag)
                return tag[:-1] + ' android:theme="@style/UnityThemeSelector">'

            mtxt_new = re.sub(
                r'<activity\b[^>]*android:name="com\.unity3d\.player\.UnityPlayerActivity"[^>]*>',
                _ensure_unity_theme,
                mtxt_new,
            )
            if mtxt_new != mtxt:
                manifest_path.write_text(mtxt_new, encoding="utf-8")
                print("  [manifest] unity.splash-enable=true + NPatchSplashActivity/UnityPlayerActivity -> @style/UnityThemeSelector")
    else:
        if manifest_path.exists():
            mtxt = manifest_path.read_text(encoding="utf-8")
            mtxt_new = re.sub(
                r'(<meta-data\s+android:name="unity\.splash-enable"\s+android:value=")true(")',
                r"\1false\2",
                mtxt,
            )
            if mtxt_new != mtxt:
                manifest_path.write_text(mtxt_new, encoding="utf-8")
                print("  [manifest] AndroidManifest.xml unity.splash-enable: true -> false")

    # 优化开屏视频 assets/new_anim_correct.mp4：
    # 1) 剥离无用静音 AAC 音轨，改为 Constrained Baseline 无 B 帧 + faststart；
    # 2) 精确裁剪为 1920x768（屏幕上方 0%..71.1%，完整含 ALA MOBILE 红字 34.6%..65.5%，
    #    严格停在 Loading... 进度条 73.5% 上方不遮挡任何加载 UI），底部 60px 柔边渐隐至纯白 #FFFFFF
    #    与下方 Unity 纯白画布实现零色差无缝拼接。
    intro_mp4 = dec_dir / "assets" / "new_anim_correct.mp4"
    if intro_mp4.exists() and shutil.which("ffmpeg"):
        orig_mp4 = ensure_backup(intro_mp4, backup_dir / "new_anim_correct.mp4")
        tmp_mp4 = dec_dir / "assets" / ".new_anim_correct.opt.mp4"
        # 用纯白 1920x768 底 + alpha 渐变把 y=708..768 平滑融入 #FFFFFF（无需慢速 geq，极快且精准）
        vf_chain = (
            "crop=1920:768:0:0,format=rgba,"
            "geq=r='r(X,Y)':g='g(X,Y)':b='b(X,Y)':a='if(gt(Y,708),255*(768-Y)/60,255)'[fg];"
            "color=c=white:s=1920x768:r=30:d=4.0[bg];"
            "[bg][fg]overlay=0:0:shortest=1,format=yuv420p"
        )
        subprocess.run(
            [
                "ffmpeg", "-y", "-v", "error",
                "-i", str(orig_mp4),
                "-filter_complex", vf_chain,
                "-an",
                "-c:v", "libx264",
                "-profile:v", "baseline",
                "-level", "4.1",
                "-bf", "0",
                "-g", "30",
                "-crf", "16",
                "-preset", "medium",
                "-pix_fmt", "yuv420p",
                "-color_range", "pc",
                "-movflags", "+faststart",
                str(tmp_mp4),
            ],
            check=True,
        )
        os.replace(tmp_mp4, intro_mp4)
        print(
            f"  [video] new_anim_correct.mp4 优化为 1920x768 柔边白底无音轨 Baseline(bf=0)+faststart "
            f"({orig_mp4.stat().st_size:,} B -> {intro_mp4.stat().st_size:,} B)"
        )

    # 若内置了 V10 开屏音效 f1_v10_sound.mp3，统一重采样至 48000 Hz（对齐 Unity OpenSL ES 与
    # Android Audio HAL 原生时钟，避免 44.1kHz -> 48kHz 触发物理扬声器重路由/SRC 抖动）
    v10_mp3 = dec_dir / "assets" / "f1_v10_sound.mp3"
    if v10_mp3.exists() and shutil.which("ffmpeg") and shutil.which("ffprobe"):
        sr = subprocess.check_output(
            [
                "ffprobe", "-v", "error", "-select_streams", "a:0",
                "-show_entries", "stream=sample_rate", "-of", "csv=p=0", str(v10_mp3),
            ],
            text=True,
        ).strip()
        if sr and sr != "48000":
            tmp_mp3 = dec_dir / "assets" / ".f1_v10_sound.48k.mp3"
            subprocess.run(
                [
                    "ffmpeg", "-y", "-v", "error",
                    "-i", str(v10_mp3),
                    "-ar", "48000",
                    "-b:a", "320k",
                    str(tmp_mp3),
                ],
                check=True,
            )
            old_sz = v10_mp3.stat().st_size
            os.replace(tmp_mp3, v10_mp3)
            print(f"  [audio] f1_v10_sound.mp3 统一重采样为 48000 Hz ({sr}Hz -> 48000Hz, {old_sz:,} B -> {v10_mp3.stat().st_size:,} B)")

    # 立即回读校验
    env_chk = UnityPy.load(str(data_path))
    sf_chk = list(env_chk.files.values())[0]
    ggm_chk = sf_chk.files["globalgamemanagers"]
    ps_chk = next(o for o in ggm_chk.objects.values() if o.type.name == "PlayerSettings").read_typetree()
    bs_chk = next(o for o in ggm_chk.objects.values() if o.type.name == "BuildSettings").read_typetree()
    _, _, _, _, _, (chk_fi, chk_fo, chk_ms) = _find_intro_timing_offsets(sf_chk)
    assert len(sf_chk.files) == orig_file_count, f"容器文件数异常: {len(sf_chk.files)} != {orig_file_count}"
    assert bs_chk["hasPROVersion"] is True
    assert ps_chk["m_ShowUnitySplashLogo"] is False
    assert ps_chk["androidShowActivityIndicatorOnLoading"] == -1
    assert abs(chk_fi - target_fi) < 1e-4 and abs(chk_fo - target_fo) < 1e-4 and abs(chk_ms - min_splash_time) < 1e-4
    if not keep_cvi_logo:
        assert ps_chk["m_ShowUnitySplashScreen"] is False
        assert len(ps_chk["m_SplashScreenLogos"]) == 0

    print(
        f"  完成: data.unity3d ({orig_data_path.stat().st_size:,} B -> {len(out_bytes):,} B), "
        f"hasPROVersion={bs_chk['hasPROVersion']}, "
        f"m_ShowUnitySplashScreen={ps_chk['m_ShowUnitySplashScreen']}, "
        f"activityIndicator={old_indicator}->{ps_chk['androidShowActivityIndicatorOnLoading']}, "
        f"whiteBg={white_boot_bg}, "
        f"fadeIn={old_fi:.2f}s->{chk_fi:.2f}s, fadeOut={old_fo:.2f}s->{chk_fo:.2f}s, minSplashTime={old_ms:.1f}s->{chk_ms:.1f}s"
    )
    return {
        "hasPROVersion": bs_chk["hasPROVersion"],
        "m_ShowUnitySplashScreen": ps_chk["m_ShowUnitySplashScreen"],
        "m_ShowUnitySplashLogo": ps_chk["m_ShowUnitySplashLogo"],
        "androidShowActivityIndicatorOnLoading": ps_chk["androidShowActivityIndicatorOnLoading"],
        "whiteBootBg": white_boot_bg,
        "logos": len(ps_chk["m_SplashScreenLogos"]),
        "fadeIn": chk_fi,
        "fadeOut": chk_fo,
        "minSplashTime": chk_ms,
    }


# ---------------------------------------------------------------------------
# 4. 同步更新 apktool.yml 的 doNotCompress
# ---------------------------------------------------------------------------

def sync_apktool_do_not_compress(dec_dir: Path) -> int:
    print("\n[4/4] 同步更新 apktool.yml doNotCompress 列表...")
    yml_path = dec_dir / "apktool.yml"
    lines = yml_path.read_text(encoding="utf-8").splitlines()

    start_idx = None
    end_idx = None
    for i, line in enumerate(lines):
        if line == "doNotCompress:":
            start_idx = i
            continue
        if start_idx is not None and not line.startswith("- "):
            end_idx = i
            break
    if start_idx is None:
        raise RuntimeError("apktool.yml 中未找到 doNotCompress: 段")
    if end_idx is None:
        end_idx = len(lines)

    # 保留非 assets/ 条目（META-INF/*.version、classes.dex、resources.arsc、扩展名等）
    non_asset_items = []
    seen = set()
    for line in lines[start_idx + 1 : end_idx]:
        val = line[2:]
        if val.startswith("assets/"):
            continue
        if val not in seen:
            non_asset_items.append(val)
            seen.add(val)

    for required in ("classes.dex", "resources.arsc", "png", "webm", "mp4"):
        if required not in seen:
            non_asset_items.append(required)
            seen.add(required)

    # 扫描全部 assets/（除 *.dat）
    assets_root = dec_dir / "assets"
    asset_items = []
    for p in sorted(assets_root.rglob("*")):
        if not p.is_file():
            continue
        rel = p.relative_to(dec_dir).as_posix()
        if rel.endswith(".dat"):
            continue
        asset_items.append(rel)

    new_block = ["doNotCompress:"] + [f"- {x}" for x in non_asset_items] + [f"- {x}" for x in asset_items]
    new_lines = lines[:start_idx] + new_block + lines[end_idx:]
    yml_path.write_text("\n".join(new_lines) + "\n", encoding="utf-8")
    print(f"  完成: 非资产条目 {len(non_asset_items)} 条 + 资产 Stored 条目 {len(asset_items)} 条")
    return len(asset_items)


# ---------------------------------------------------------------------------
# 主入口
# ---------------------------------------------------------------------------

def main() -> int:
    parser = argparse.ArgumentParser(description="Ala Mobile Pro 离线全量 DLC 内置 + 去检查 + 去 Unity 开屏")
    parser.add_argument("--dec-dir", required=True, type=Path, help="apktool 反编译目录（如 build/v8.1.0-beta2-coex-dec）")
    parser.add_argument("--dump", required=True, type=Path, help="对应游戏版本的 Il2CppDumper dump.cs")
    parser.add_argument("--cache-dir", type=Path, default=Path("build/dlc-cache"), help="DLC 下载缓存目录")
    parser.add_argument("--offline", action="store_true", help="离线模式（使用本地缓存，不联网）")
    parser.add_argument("--keep-unreferenced", action="store_true", help="保留官方底包里未被引用的旧 bundle")
    parser.add_argument("--keep-cvi-logo", action="store_true", help="仅去除 Made with Unity Logo，保留 CVi Games Logo")
    parser.add_argument("--min-splash-time", type=float, default=4.0, help="IntroLogoManager.minSplashTime（默认 4.0s 对齐开屏视频）")
    parser.add_argument("--black-boot-bg", action="store_true", help="冷启窗口保持黑底（默认纯白底无缝衔接白底开屏）")
    parser.add_argument("--skip-dlc", action="store_true", help="跳过 DLC 内置与 Addressables 改写")
    parser.add_argument("--skip-so", action="store_true", help="跳过 libil2cpp.so 修补")
    parser.add_argument("--skip-splash", action="store_true", help="跳过 Unity 开屏去除")
    args = parser.parse_args()

    dec_dir = args.dec_dir.resolve()
    if not (dec_dir / "apktool.yml").exists():
        raise SystemExit(f"错误: {dec_dir} 不是有效的 apktool 反编译目录（缺少 apktool.yml）")

    backup_dir = dec_dir.parent / f"{dec_dir.name}.orig-backup"

    if not args.skip_dlc:
        bake_dlc_and_addressables(
            dec_dir=dec_dir,
            backup_dir=backup_dir,
            cache_dir=args.cache_dir.resolve(),
            offline=args.offline,
            prune_unreferenced=not args.keep_unreferenced,
        )
    if not args.skip_so:
        patch_libil2cpp(dec_dir=dec_dir, backup_dir=backup_dir, dump_path=args.dump.resolve())
    if not args.skip_splash:
        patch_unity_splash(
            dec_dir=dec_dir,
            backup_dir=backup_dir,
            keep_cvi_logo=args.keep_cvi_logo,
            min_splash_time=args.min_splash_time,
            white_boot_bg=not args.black_boot_bg,
        )

    sync_apktool_do_not_compress(dec_dir=dec_dir)
    print("\nALL DONE! 可以直接执行 apktool b --use-aapt2 -> zipalign -> apksigner -> NPatch 终签。")
    return 0


if __name__ == "__main__":
    sys.exit(main())
