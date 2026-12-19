# HANDOFF — 读全文再开始干活

生成时间: 2026-12-19T21:05:00+08:00 · Git HEAD（参考最近提交）: `6a866f3` 之后的本地分支拆分提交
信任规则: [V] = 已用命令验证；[?] = 待复核，当线索对待；[X] = 已证伪，别用。

## 0. 复核（下一会话先做）
- 锚点: `main` 基于 `origin/main` (`6a866f3`) 新增两个本地剥离提交（不改写远端历史、未 push）：① 剥离真实 F1 引擎声浪（保留 `8.1.0 Beta 2 / 200153` 适配）；② 剥离隐藏游戏 HUD 与 6 自由度相机调校。
- 两项功能已分别独立保存至本地分支（均未 push）：
  - `feat/engine-sound`：包含完整 `AENG v4 / FGR4` 声浪系统 + `IRDSCarCamera` 只读视角探针解耦 + MCL39 v3 换挡耦合与双声部啸叫调校。
  - `feat/camera-adjust`：包含快速三击隐藏游戏 HUD、空白 3/5 击消歧、近车指示隐藏与隐藏态 6 自由度相机调校。
- 历史交接归档保留于 `.handoffs/20261216234454-handoff.md` 与 `.handoffs/20261130205506-handoff.md`。
- 漂移检查: 先跑 `git branch -vv`、`git status --porcelain` 与 `git log --graph --oneline --decorate -n 8`。

## 1. 当前状态
- `main`：纯净 `8.1.0 Beta 2 (200153)` 适配 + 涂装 v5 + 内置免管理器 NPatch 875 + 踏板/TC/ABS/圈速/DLC 护栏/120 FPS（不含隐藏 HUD、调视角与真实 F1 引擎声浪）。
- `feat/engine-sound`（从干净 `main` 切出）：待用户实驾验收 MCL39 v3 换挡耦合与双声部啸叫，以及其余 9 套 PU。
- `feat/camera-adjust`（从干净 `main` 切出）：完整隐藏 HUD + 调视角独立分支，待按需合回 `main`。

## 2. 合并回 `main` 注意事项
- 两分支均以剥离后的干净 `main` 为基点，彼此正交、可独立编译与合并。
- `feat/engine-sound` 内置了最小 `IRDSCarCamera` 只读视角索引探针（因 `ShadowHook` 为 `UNIQUE` 模式且不含 `hud_hide_hook.c`）。**同时合入两分支时**，需将 `engine_sound_hook.c` 的视角读取切回共享 `hud_hide_get_cam_view_state()` 并去掉重复的 `IRDSCarCamera` hook。
