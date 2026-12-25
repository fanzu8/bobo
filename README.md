# 波波（bobo）· 声波测试台（v1.0.0）

声学信号发生器 + 示波器 + 锁相接收器，支持 Android 与 macOS（Apple Silicon），同一套检测算法与默认设置。

| 发射 TX | 接收 RX（自动识别 + 自动基线 + Δ） |
| --- | --- |
| ![发射 TX](docs/screenshot-tx.png) | ![接收 RX](docs/screenshot-rx.png) |

> Android 真机界面（ANA-AN00）。App 内顶部标题：中文 `隔音效果检测` / 英文 `bobo`；桌面图标名：中文 `波波` / 英文 `bobo`。

## 功能

- **三种模式**
  - 发射 TX：20–20000 Hz，正弦/三角/方波/锯齿，频率自定义或预设，幅度 0–100%
  - 接收 RX：麦克风锁相接收，自动检测频率与波形（正弦/三角/方波/锯齿 + 置信度），也可手动指定
  - 环回 LOOP：单机同时收发；上方是手动发射设置，下方示波器自动检测接收频率与波形（检测范围限定在发射频率附近，避免被环境哼声抢锁）
- **默认值**：TX `正弦 / 1024 Hz / 50%`；RX 频率与波形均“自动”；LOOP `正弦 / 1024 Hz / 30%`
- **示波器**：双 Y 轴（左轴恢复波形 FS，右轴电平 dBFS 趋势），趋势窗口 15 秒–24 小时，默认 30 秒
- **隔音基线**：RX/LOOP 在首个连续 16 次稳定读数后自动记录基线；支持手动输入、清除、重设；`清除` 后本次接收不再自动抓取
- **Δ dB**：显示实时电平相对基线的绝对差值，图内虚线与电平下方读数同时显示
- **语言**：默认跟随系统，可切换中文/English；右上角交叉显示另一语言（中文页 `EN ▾` / 英文页 `中文 ▾`），设置持久化
- **算法**：48 kHz/16-bit 采集；FFT 16384 Hann + 32768 复 FFT；2f–7f 谐波 softmax 分类；I/Q 锁相 + IIRJ 4 阶 Butterworth 2.5 Hz + 0.4 s 功率平滑；稳定判定为 16 次读数幅值峰峰波动 ≤1.2 dB 且相位残差 ≤5°

## 平台与版本

| 平台 | 说明 | 安装包 |
| --- | --- | --- |
| Android | `com.bobo.app`，minSdk 26 / targetSdk 34，`app/` + `shared/` | `dist/bobo-1.0.0.apk`（SHA-256 `2ba356f909e7a8580f5acd12aab155f97332c5580b84905621796e88a0baa101`） |
| macOS | 仅 Apple Silicon（arm64，macOS 11+），`desktop/` + `shared/`；JDK 17 运行时 + Java Sound | `dist/mac/bobo-mac-arm64-1.0.0.dmg`（本地构建产物，已忽略；SHA-256 `86be2a1ca60dd8a360cbfb946eb66e7de908b0acf372b1b48b839063520261cd`） |

当前版本：`v1.0.0`（`versionCode 1`）。

## 构建与安装

### Android

```bash
export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
./gradlew assembleRelease
adb install -r app/build/outputs/apk/release/app-release.apk

# 卸载旧包并清除全部数据/旧设置后全新安装（推荐默认值测试）
scripts/clean-install.sh dist/bobo-1.0.0.apk <serial>
```

- 本地 Release 默认用本机 Android Debug 证书签名，仅本地测试用；正式发布通过 GitHub Actions Secrets 配置发布密钥（见下表）
- 卸载清理：`allowBackup=false` + 数据提取排除规则，卸载即删除 `bobo_prefs` 等全部本地设置，重装不恢复旧设置

### macOS（Apple Silicon）

```bash
export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
./gradlew -p desktop run          # 调试运行
desktop/package-mac.sh            # 生成 dist/mac/bobo.app + DMG（arm64）
desktop/uninstall-mac.sh          # 卸载并删除全部本地设置
```

- 设置保存于 `~/Library/Application Support/bobo/prefs.properties`，不随安装包分发
- 首次 RX/LOOP 启动需在系统提示中允许麦克风
- DMG 当前为 ad-hoc 本地签名；发给其他 Mac 需用 Developer ID 签名并公证（notarization），否则 Gatekeeper 会拦截
- `package-mac.sh` 需要带 jlink/jmods 的完整 JDK 17+（脚本会自动查找 `~/.gradle/jdks` 下的 Temurin）
- 本地测试请保持较低系统音量（Mac 测试保持 6%）

## GitHub Actions 自动构建与 Release

工作流：`.github/workflows/android-release.yml`（Android & macOS Build & Release）

| 触发 | 行为 |
| --- | --- |
| push `main` / Pull Request | 并行构建 Android APK + macOS arm64 DMG，作为 Actions artifact 上传（保留 30 天），不发布 Release |
| push tag `v*`（如 `v1.0.0`） | 两个任务都成功后创建/更新 GitHub Release，上传 `bobo-<version>.apk`、`bobo-mac-arm64-<version>.dmg` 及 `.sha256` |
| 手动 `workflow_dispatch` | 只构建并上传 artifact；填写 `tag` 时同时发布 Release |

| Job | Runner | 说明 |
| --- | --- | --- |
| `build` | `ubuntu-latest` | JDK 17 + Android SDK 36，`./gradlew assembleRelease` |
| `macos` | `macos-15`（arm64） | JDK 17 Temurin，运行 `desktop/package-mac.sh` 生成 DMG，校验 arm64/Info.plist/签名后上传 |
| `release` | `ubuntu-latest` | 仅在 tag 或手动填写 tag 时运行，使用 `GITHUB_TOKEN` 发布 Release |

**Android 正式签名 Secrets**（未配置时回退临时 debug 签名，只能全新安装，不能覆盖升级）：

| Secret | 内容 |
| --- | --- |
| `ANDROID_KEYSTORE_BASE64` | 发布 keystore 的 base64 文本 |
| `ANDROID_KEYSTORE_PASSWORD` | keystore 密码 |
| `ANDROID_KEY_ALIAS` | 密钥别名 |
| `ANDROID_KEY_PASSWORD` | key 密码 |

> Release 发布需要仓库 Actions 权限为 **Read and write permissions**。macOS runner 目前只用 ad-hoc 签名，尚未接入 Apple Developer 证书与公证。当前仓库未配置远程、未推送 tag。

## 目录结构

```text
app/                 Android 应用（com.bobo.app）
shared/              共享自动检测器 ToneAutoDetector.java
desktop/             macOS Apple Silicon 应用（Swing + Java Sound）与打包脚本
scripts/             Android 清理安装脚本
docs/                README 截图
dist/                Android APK（dist/mac/ 为本地 Mac 构建产物，已忽略）
.github/workflows/   Android + macOS 自动构建与 Release
```

## 说明与限制

- dBFS 是数字满量程相对电平，不是校准声压级；绝对声压请用声级计校准
- 幅度百分比是相对系统媒体音量的输出增益，App 不会自动限制系统音量，测试时请自行保持低音量
- 麦克风输入可能受系统降噪/AGC影响，不同机型幅值需实测对比
- 微信小程序尚未开始开发（名称预留 `隔音效果检测`），当前仓库不含小程序代码
