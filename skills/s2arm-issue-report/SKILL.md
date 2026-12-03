---
name: s2arm-issue-report
description: 给 S2Arm 上游（jhaizhou-ops/S2Arm）提 issue、回复 issue、补充诊断、按模板回报游戏问题的完整工作流。触发场景：给 S2Arm 上游开新 issue / 回复维护方 / 抓诊断包与 logcat / 上传日志附件 / 按维护方点名 commit 重编验证并回帖。覆盖模板字段、日志取舍、附件纪律（不贴 zip、gist 替代、脱敏规则）、验证循环、设备与环境速查。
---

# S2Arm 上游 issue 反馈（s2arm-issue-report）

给上游仓 `github.com/jhaizhou-ops/S2Arm` 提问题、跟进、补证据的固定打法。以下纪律在 2026-12-03 实战验证过，出处 issue 号标在行尾。

## 1. 提 issue：模板与提交

- 模板文件：`~/mygitworks/S2Arm/.github/ISSUE_TEMPLATE/问题回报.yml`，写之前先读它。字段清单（顺序即正文顺序）：
  1. 游戏名与版本（含 Title ID，16 位，如 `0100726014352000`）
  2. S2Arm 版本（一键出包命令的，填出包结束打印的包号）
  3. 在哪台设备上出的问题（iPhone / iPad / Mac / 出包的电脑）
  4. 诊断码或诊断包（`D-` 码 / zip / host.log）
  5. 设备型号与系统版本
  6. iPhone/iPad 用什么装的包（Mac 问题可不填：AltStore Classic / Xcode / PlumeImpactor / SideStore / 其他）
  7. 包号（如 `8cf4073a1-1337665b`）
  8. 现象（发生了什么、期望是什么；画面问题说清哪一关/哪个菜单）
  9. 能复现吗（每次都会 / 有时会 / 只遇到过一次）
  10. 怎么复现（从打开 App 起一步步写）
  11. 截图 / 录屏
- 标题：`[问题] ` 前缀 + 一句话结论，例：`[问题] 马里奥赛车世界运行起来会闪屏`（#2451 好样例）
- 仓配置 `blank_issues_enabled: false`：禁自由格式，一律按模板字段逐字段写正文（#2451 曾返工的教训）
- **不加标签**：普通账号无 triage 权限，`gh issue edit --add-label` 会被拒
- 提交：字段写进临时 md（字段名做小节标题，无内容的字段写 `_No response_`，排版照 #2451），然后：

  ```bash
  gh issue create --repo jhaizhou-ops/S2Arm \
    --title "[问题] <一句话结论>" \
    --body-file /tmp/issue-<游戏>-<titleId>.md
  ```

- 正文排版参照：`gh issue view 2451 --repo jhaizhou-ops/S2Arm`

## 2. 日志怎么写：哪些行进 issue

- 死因行 grep 模式：`【红】`、`FATAL`、`fatal signal`、`abort 栈扫描`：

  ```bash
  unzip -p <诊断包.zip> logs/host.log | grep -E "【红】|FATAL|fatal signal" | head -4
  ```

- 性能类 issue 必带运行读数：host log 的 `nvk present: 分时（目标帧率）` 行（目标帧率/实际帧率/达标率/慢帧数），格式用「期望 → 真结果」对位表
- 关键行贴 issue 正文，**全量日志走 gist**（网页直接可读，维护方接受，#2464）：

  ```bash
  gh gist create <脱敏log> manifest.json \
    --desc "S2Arm 诊断：<游戏> <titleId> <设备> 崩点摘要（#<issue号>）"
  ```

  gist 链接贴进 issue 正文；正文里给崩点摘要（如「崩溃前最后两条 setshaders 是 stage=5 计算着色器」），别让维护方在全文里找
- 一个 issue 只报一个独立缺陷，不合并；多设备同族错误在各帖备注里互相引用（#2462/2463/2464/2465 同批四款全部分帖）

## 3. 诊断包与 logcat 怎么抓

- 游戏内导出：游戏 App →「导出诊断包」→ 落在 `/sdcard/s2arm/log/S2Arm-诊断-*.zip`；pull 回来后：

  ```bash
  adb pull <zip 路径>
  unzip -p <zip> manifest.json     # 认游戏：package / title_id 字段
  unzip -p <zip> logs/host.log     # 看死因
  ```

- 平板有 root 可直读私有目录：
  `/data/data/org.s2arm.game.<titleId小写>/files/user/0/saves/<TITLEID>/ryujinx-android/`
  （`host-N-PID-XXXX.log` 是会话日志）
- 包号（versionCode）：

  ```bash
  adb shell dumpsys package org.s2arm.game.<titleId> | grep versionCode
  ```

- **crash 缓冲**（崩完还在，能拿全 backtrace）：

  ```bash
  adb logcat -b crash -d
  ```

  取 `Build fingerprint` + pid/tid + `#00` 起若干帧；把两次崩的 pc / fault addr 对比能证明崩点稳定（#2464）

- **脱敏事实**：诊断包导出时 `DiagnosticRedactor`（android/app/src/main/java/org/s2arm/android/DiagnosticRedactor.java，`redact()`）把 key= 等统一替换成 `[REDACTED]`；**logcat 不脱敏**。维护方要「原值」时从主缓冲抓，日志行内容与诊断包逐字段一致（addr/ncode/scan）可直接对上（#2464）：

  ```bash
  adb logcat -d | grep "setshaders" | tail -4
  ```

- 标准报告（输出 report.md + 脱敏 logs；输出目录不能重名）：

  ```bash
  cd ~/mygitworks/S2Arm && python3 tools/diagnostic_report.py <zip> --output /tmp/<目录>
  ```

- 设备性能读数即时抓：`adb logcat -d | grep "S2Arm" | grep 目标帧率`

## 4. 附件纪律（维护方明说的规矩）

- **不在帖子里贴 zip**：维护方按规矩不下载、不打开帖内压缩包（#2464、#2467 同口径）
- 正式通道是 App 内「故障报修」拿 `D-` 码；但**安卓 0.1.0-dev 游戏 App 没有这个入口**（只有导出/保存）。#2464 已说明、维护方已撤回该要求并接受 gist 替代——别再为拿不到 D- 码卡住
- 密钥（prod.keys）、游戏文件（NSP/XCI）、存档绝不进 issue / gist / 评论
- 日志贴前确认已脱敏：诊断包自带脱敏；logcat 原行只在维护方点名要 hash 原值时贴，`key=` 是内容哈希不含个人信息，可贴（#2464 维护方原话）
- 源文件（.nsp/.xci）被 builder 消费后就没了，设备 `/sdcard/Download` 是唯一源存放处——提 issue 前想清楚重出包验证要不要留源
- 缺什么让维护方开清单，按清单逐项补、一次性给全（#2464「麻烦再补三样」的循环）

## 5. 维护方回复后的验证循环

- 维护方常点名 commit（例：「用 `a05ce847a` 或之后重编引擎」，#2463/#2465）。核对方法：

  ```bash
  cd ~/mygitworks/S2Arm
  git fetch origin main
  git rev-parse HEAD
  git merge-base --is-ancestor <commit> origin/main   # 退出码 0 = 本地已包含
  git pull --ff-only origin main                      # 只同步上游，零改动
  ```

- 重编链：`engine_template.py` → `packaging/build_payload.sh` → builder APK → 装机 → 重出包验证（细节见 s2a-builder/packaging/build_payload.sh 头注释）
- 验证结果回帖：什么 commit、什么现象（期望 → 真结果），持续到维护方收口
- 维护方说「不用再贴日志」就停，别追加（#2464 尾：#2462/2463/2465 已免贴）
- 出包侧问题（如 npdm 程序号不一致，#2462）：维护方要求「用自己从卡带/主机重新导出的原件再试」，换源验证后也要回帖结果

## 6. 环境速查

- 上游仓：`github.com/jhaizhou-ops/S2Arm`，gh 一律带 `--repo jhaizhou-ops/S2Arm`；本地 `~/mygitworks/S2Arm`（内容只读）
- 设备（serial 是设备唯一标识，不写进文档；用 `adb devices` 查）：
  - 手机：adb serial 写作 `<手机serial>`（Redmi manet / SM8650 / MIUI Android16，无 root，大传输走 USB）
  - 平板：adb serial 写作 `<平板serial>`（联想 Y700 / SM8750，有 root）
- 诊断包工作目录：`/tmp` 下按游戏/issue 建目录收 raw zip + 报告；要用户网页上传的文件放 `~/Downloads/` 并按 issue 号命名
- 实战范例：见同目录 `references/`（#2451 排版样例、#2464 全流程）
