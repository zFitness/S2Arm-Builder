# s2a-builder

[English](README.md) | **简体中文**

[![build](https://github.com/zFitness/S2Arm-Builder/actions/workflows/build.yml/badge.svg)](https://github.com/zFitness/S2Arm-Builder/actions/workflows/build.yml)
![License](https://img.shields.io/badge/license-GPL--3.0--or--later-blue.svg)
![Platform](https://img.shields.io/badge/platform-Android%208.0%2B%20ARM64-green.svg)
![upstream](https://img.shields.io/badge/upstream%20pinned-S2Arm%20v0.7.1-orange.svg)
![BYOG](https://img.shields.io/badge/BYOG-bring%20your%20own%20games-ff69b4.svg)

**s2a-builder**（`com.s2arm.builder`）是一个安卓单页 app：把 [S2Arm](https://github.com/jhaizhou-ops/S2Arm)
出包管线装进一个 `payload.pkg`，让平板/手机**无电脑**构建并运行 Switch 游戏移植包。

- **改写，而非模拟**：游戏代码在出包时被改写成 ARM64，图形直连 Vulkan——运行时没有
  指令翻译层挡在热路径上。
- **无电脑全流程**：抽取、改写、出包、装机全部在设备上完成，跑在 app 自己解包并驱动的
  guest Linux 环境里。
- **BYOG**（Bring Your Own Games，自带游戏）：app 不带任何游戏文件、密钥、固件——
  只移植玩家自备的游戏文件。
- **上游只读**：本仓延续 S2Arm 的安卓线；上游引擎仓只读消费，钉版 v0.7.1，
  所有适配打在 payload 副本 / 本仓 packaging 上。

---

## 目录

- [📸 界面截图](#-界面截图)
- [✨ 特性](#-特性)
- [🔧 工作原理](#-工作原理)
- [📦 从源码构建](#-从源码构建)
- [📲 装机与验证](#-装机与验证)
- [📱 设备要求](#-设备要求)
- [📚 文档地图](#-文档地图)
- [⚖️ 许可与边界](#️-许可与边界)

## 📸 界面截图

| 设备端一键出包：实时日志（52 秒安卓出包完成，两件套交付） | 通用 App 封面墙：一款游戏一张卡，点卡片即玩 |
|---|---|
| ![构建页](docs/images/screenshot-build.jpg) | ![游戏库](docs/images/screenshot-library.jpg) |

## ✨ 特性

| 特性 | 说明 |
|---|---|
| 🎮 游戏库封面墙 | 一款游戏一张卡（封面 / 名称 / titleId / 体积），点卡片直接起局 |
| 📱 设备端一键出包 | oneclick 管线在 guest 环境里跑，实时进度与日志可见，构建后台化 |
| 📦 两件套交付 | 通用 App + `android-delivery/<程序号>/`（上游 4b0f4c42 契约），构建默认不导出玩家可见 APK |
| 🎛️ 内置 GPU 驱动 | Turnip v39 两个 zip 随包分发（Gen8 必带 + 非 Gen8 Adreno 覆盖），设置里一键安装 |
| 🔌 无电脑全流程 | 解包 → 抽取 → 改写 → 出包 → 就位，全部在设备上完成；`payload.pkg` 装载整条管线 |

## 🔧 工作原理

app 本体只是一个壳（shell）：构建期把整条出包管线组装成 `payload.pkg`（不入库），
首次冷启动解包进 app 的 `files/` 目录，之后以 guest 进程驱动 S2Arm 管线。

```
payload.pkg（packaging/build_payload.sh 组装，gitignore 约定不入库）
  ├─ rootfs/                  nixport rootfs（patched glibc + Python 3.13 + coreutils，
  │                           桌面/GPU/编解码已裁）
  ├─ tool/toolchain/dotnet/   .NET runtime（nx_unpack 在它上面跑）
  ├─ tool/s2a/                S2Arm 源码树（pack/ runtime/ android/tools …，钉版 v0.7.1）
  ├─ tool/s2a/Binaries/…      预编通用引擎 App + C rewriter + dsh_vklib + 抽取工具宿主
  ├─ tool/nx_unpack/          解包器（linux-arm64）
  └─ s2a-fonts/               共享字体（*.bfttf）
        │   首次冷启动 · Env.rebuild 解包
        ▼
app files/ 目录 ──► guest 进程跑 oneclick 管线（实时 --events 进度）
                       │
                       ▼
                 游戏进库 · 点卡片即玩
```

两个刻意的细节：

- **载荷钉版**：S2ARM_REF 钉在固定提交（当前 v0.7.1）。载荷是「上游快照 + 本仓补丁」的
  确定产物，不随工作区 HEAD 漂移。
- **targetSdk = 28 是刻意的**：SDK 29 起对 app data 强制 W^X，会拦 guest 里的原生程序；
  `minSdk = 26`（Android 8.0+）。

## 📦 从源码构建

构建链按序三步（约定详见 [AGENTS.md](AGENTS.md)）：

**1. 编引擎**（S2Arm 上游仓，只读产出）：

```bash
cd ~/mygitworks/S2Arm && \
JAVA_HOME=~/Library/Java/JavaVirtualMachines/jbr-17.0.14/Contents/Home \
/tmp/s2a-venv/bin/python android/tools/engine_template.py --out /tmp/s2a-engine
```

> ⚠️ **两个环境坑**
> - JDK 必须用 Android Studio 的 JBR 17（上面 `JAVA_HOME`）；sdkman 的 Graal JDK 17
>   会在 jlink 挂 `JdkImageTransform`。
> - python 必须用带 Pillow 的 `/tmp/s2a-venv/bin/python`；系统 python3 无 PIL
>   且 PEP 668 限装。

**2. 组 payload**（本仓）：

```bash
cd ~/mygitworks/s2a-builder && \
PATH=/tmp/s2a-venv/bin:$PATH bash packaging/build_payload.sh
```

输入缓存位置可用环境变量覆盖（`NX2A_CACHE` / `S2ARM_REPO` / `S2A_ENGINE` / `S2A_FONTS` /
`PAYLOAD_BIN` 等，见[脚本头注释](packaging/build_payload.sh)）。

**3. 出 builder APK**：

```bash
JAVA_HOME=<JBR-17> ./gradlew assembleDebug
```

另有五阶段云端 CI 流水线（provision → engine → payload → app → publish），
手动触发：见 [build.yml](.github/workflows/build.yml)。

## 📲 装机与验证

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

- 装完**冷启动一次**，让 payload 重解包。
- 在 `adb shell run-as com.s2arm.builder` 下核对 `files/tool/s2a/engine.json` 的 commit
  是否为钉版提交。
- **包名迁移**：applicationId 已于 2026-12-05 从 `com.s2a.builder` 迁至 `com.s2arm.builder`
  （旧包数据不迁移，两包互斥）。升级设备先 `adb uninstall com.s2a.builder` 再装新包；
  内部历史包名 `com.nx.android` 不受影响。

## 📱 设备要求

| 项目 | 要求 |
|---|---|
| 系统 | Android 8.0+（minSdk 26），ARM64 |
| GPU | Adreno（内置 Turnip 驱动覆盖 Gen8 与非 Gen8） |
| 存储 | payload 解包 + 游戏本体，建议预留 20 GB+ |
| 实测机型 | Redmi manet（SM8650，MIUI Android 16）· 联想 Y700（SM8750，root/KernelSU 可用） |

> MIUI 设备 adb 装机需关闭 `verifier_verify_adb_installs`（MIUI 的 adb 安装校验）。

## 📚 文档地图

| 文档 | 内容 |
|---|---|
| [docs/踩坑记录.md](docs/踩坑记录.md) | 全过程踩坑记录——平板端跑通、云端流水线首跑（十二轮迭代）、app 真机迭代，每条「现象 → 根因 → 修法」 |
| [docs/发布.md](docs/发布.md) | 发版流程：签名身份（机器 debug 钥）、钥备份、本地签名构建、GitHub Release |
| [NOTICE.md](NOTICE.md) | 许可声明与第三方组件清单（含内置 Turnip GPU 驱动的来源与许可） |
| [AGENTS.md](AGENTS.md) | 构建链速查与硬约束 |

## ⚖️ 许可与边界

- **许可**：GPL-3.0-or-later，声明见 [NOTICE.md](NOTICE.md)；内置 GPU 驱动
  （Turnip，Mesa freedreno）为 MIT，zip 再分发合规。
- **不携带任何游戏内容**：不带游戏文件、密钥、固件，也不带任何从其中提取的内容——
  只移植玩家自备的游戏文件（BYOG）。
- **上游只读**：S2Arm 引擎仓内容只读，所有适配打在 payload 副本 / 本仓 packaging，
  不改上游仓任何文件。
- **不越玩家边界**：游戏包（`org.s2arm.game.*`）与用户源文件（.nsp/.xci）不碰；
  未实现的引擎服务一律报红，不静默兜底。
