# s2a-builder — Agent 常驻说明

## 这个仓是什么

- 安卓单页 app（applicationId `com.s2arm.builder`，2026-12-05 从 `com.s2a.builder` 迁来，旧包数据不迁移；内部历史包名 `com.nx.android` 不动）：经 `payload.pkg` 装载 S2Arm 出包管线，让平板/手机无电脑构建并运行 Switch 游戏移植包。
- 上游引擎仓 `~/mygitworks/S2Arm` **内容只读**：适配一律打在 payload 副本 / 本仓 packaging，不改 S2Arm 仓任何文件。

## 构建链（按序，两处环境坑）

1. 编引擎（S2Arm 仓，只读产出）：
   ```bash
   cd ~/mygitworks/S2Arm && \
   JAVA_HOME=~/Library/Java/JavaVirtualMachines/jbr-17.0.14/Contents/Home \
   /tmp/s2a-venv/bin/python android/tools/engine_template.py --out /tmp/s2a-engine
   ```
   - 坑 1：JDK 必须用 Android Studio 的 JBR（即上面 JAVA_HOME）；sdkman 的 Graal JDK 17 会在 jlink 挂 JdkImageTransform。
   - 坑 2：python 必须用带 Pillow 的 `/tmp/s2a-venv/bin/python`；系统 python3 无 PIL 且 PEP668 限装。
2. 组 payload（本仓）：
   ```bash
   cd ~/mygitworks/s2a-builder && \
   PATH=/tmp/s2a-venv/bin:$PATH bash packaging/build_payload.sh
   ```
   输入缓存位置见脚本头注释（NX2A_CACHE / S2ARM_REPO / S2A_ENGINE 等环境变量）；`payload.pkg` / stamp / manifest 被 .gitignore，不入库是仓库约定。
3. 出 builder APK（本仓）：`JAVA_HOME=<JBR> ./gradlew assembleDebug`。
4. 装机验证：`adb install -r` 到设备 → 冷启动让 payload 重解包 → `adb shell run-as com.s2arm.builder` 下核对 `files/tool/s2a/engine.json` 的 commit。（旧包 com.s2a.builder 已弃：两包互斥，升级设备先 `adb uninstall com.s2a.builder` 再装新包。）

## 硬约束

- 不 push 任何远端；S2Arm 仓不做任何 git 写操作（`status` / `log` 只读可以）。
- 游戏文件、密钥、存档不进仓、不进 issue / gist / 评论。
- 设备上 `files/build/out/android-releases` 是旧契约（每款 APK）的 `--reuse-from` 硬链源，新契约（两件套交付，swap-delivery-to-two-piece）已不使用；包名迁移卸旧装新后该目录随旧包丢弃，无需保留。
- 游戏包（`org.s2arm.game.*`）与用户源文件（.nsp/.xci）不碰。

## skill 加载路由（按需，不重复其内容）

- 给 S2Arm 上游提 issue / 回复 issue / 补诊断 / 按模板回报游戏问题 → 先读 `skills/s2arm-issue-report/SKILL.md`。
- 设计沉淀在 `my-docs/` 三专栏：能力专栏、学习专栏、演进专栏。

## 设备速查

- 手机 adb serial `<手机serial>`（用 `adb devices` 查）：Redmi manet（SM8650，MIUI Android16），无 root；MIUI adb 装机需关 `verifier_verify_adb_installs`（已关）。
- 平板 adb serial `<平板serial>`（同上）：联想 Y700（SM8750），root/KernelSU 可用；用户常拔走把玩。
