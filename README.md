# 幕影 · Muvio

支持自定义片源、跨源搜索、内置网页番号站内播放、视频离线下载、同集自动换源与本地离线 AI 中文字幕的 Windows 桌面播放器。界面使用 Qt Quick Controls 构建，Windows 版默认使用 libmpv 负责流媒体缓存、解码、音画同步和音频输出。PyAV 继续用于进度条预览、下载和字幕音频提取。

![幕影 Muvio 界面](preview.png)

## 快速使用

1. **管理片源**：点击顶栏「片源管理」，可筛选、全选、启停、移除、单源检测或**一键批量测活并停用失效源**；也可直接粘贴清单、点击「载入预置清单」或粘贴清单链接点击「从链接导入」。
2. **搜索与续播**：在左侧输入片名或番号（如 `ABC-123`、`abc123`、`FC2-PPV-123456`），或切换「自动 / 片名 / 番号」模式。按 `Ctrl+K` 可快速聚焦搜索框；未搜索时左侧会自动显示**最近观看与续播进度列表**，点击直接续看。选中影片后可在底部切换片源、线路和剧集，点击「播放正片」开始播放；遇到 HTTP 404 时会自动刷新地址并尝试同集备用线路。
3. **播放控制与快捷键**：点击「打开文件」（`Ctrl+O`）播放本地视频；点击「播放链接」（`Ctrl+L`）播放 HTTP / HTTPS 视频直链或 HLS（`.m3u8`）清单。控制栏支持 **0.75x ~ 2.0x 保持音调倍速播放**；支持 `F11` 全屏、`Esc` 退出、`Space` 暂停/继续、`← / →` 快退/快进 10 秒、`↑ / ↓` 调音量、`M` 静音切换。
4. **视频下载与离线保存**：选中影片剧集后可点击底部「下载」，或在播放网络视频时点击控制栏的下载图标一键保存；点击顶栏「下载管理」可查看实时进度/速度、粘贴直链或 `.m3u8` 新建下载、更改保存目录、取消/重试任务，下载完成后可直接点击「播放」或「定位」。支持 HTTP(S) 直链与 HLS（含 MissAV 等受保护线路）无损封装为本地 MP4（零转码、最多同时 2 个任务）。
5. **关闭与持久化**：点击视频区右上角「关闭视频 / 关闭详情」可清空当前画面与选集信息，左侧结果仍保留。片源配置、音量、字幕偏好、下载目录与最近观看记录均保存在本机。

支持 MacCMS 风格 JSON / XML 目录接口、TVBox `type=1` JSON 源、自定义 JSON 扩展接口及内置网页番号片源。

## 本地中文字幕

播放视频后，点击底部控制栏右侧的字幕图标按钮，选择原声音轨语言与推理设备，点击「生成字幕」即可在画面底部显示离线中文字幕：

- **分段预读、外挂与导出**：播放器优先处理当前播放位置所在的 30 秒片段，再在后台向前预读；等待首段时可手动点播放提前继续观看。生成结果按视频地址、版本和语言缓存于本机，拖动到已预读区间内会自动复用当前会话。字幕设置弹窗同时支持**加载本地 `.srt / .vtt` 外挂字幕**及**将已生成字幕导出为 `.srt` 文件**。
- **离线模型下载与路径管理**：
  - **自动选源与镜像回退**：首次生成字幕时自动下载约 985 MB 模型（内置断点续传与 SHA-256 校验），语音识别与翻译全程在本机执行。未检测到系统代理时**自动优先走国内镜像** `https://hf-mirror.com`（失败自动回退 `huggingface.co`）；检测到系统代理时优先走官方源（失败自动回退镜像）；也可通过环境变量 `HF_ENDPOINT` 手动指定镜像地址。
  - **界面修改模型位置**：在字幕设置弹窗的「模型位置」中可直接点击**更改**选择任意文件夹（或手动输入路径回车）、点击**打开**快速定位目录、或点击**默认**恢复默认路径；若所选目录下存在 `subtitle-models` 完整子目录会自动识别。
  - **目录优先级**：`FILMLIBRARY_MODELS_DIR` 环境变量 > 界面自定义模型位置 > EXE 同级完整的 `subtitle-models` 目录 > 默认 `%LOCALAPPDATA%\FilmLibrary\subtitle-models`（字幕缓存在 `%LOCALAPPDATA%\FilmLibrary\subtitle-cache`）。升级便携目录（如 `dist\subtitle-cuda\`）时只需替换 `FilmLibrary.exe`，保留旁的 `subtitle-models` 与 `cuda` 目录即可免重新下载。
- **模型说明**：语音转写使用 [faster-whisper Small](https://huggingface.co/Systran/faster-whisper-small)（中文与粤语直接输出），外语翻译使用 [Meta M2M100 418M](https://huggingface.co/facebook/m2m100_418M) 的 [CTranslate2 INT8 转换版](https://huggingface.co/mydubber-org/m2m100-418M-ct2-int8)。

### NVIDIA CUDA 加速

- 无独立 NVIDIA 显卡时选择「自动」或「CPU」，使用 CPU INT8 推理。
- 使用 NVIDIA 显卡加速需安装支持 CUDA 12 的驱动、CUDA 12 的 cuBLAS 与 cuDNN 9，重启客户端后选择「CUDA（NVIDIA）」即可让转写与翻译两步均运行在 GPU 上。Windows 下会自动查找系统 `PATH`、`CUDA_PATH`、`CUDNN_PATH` 与 EXE 同级 `cuda` 目录。[CUDA 12.x 下载](https://developer.nvidia.com/cuda-toolkit-archive) · [cuDNN 安装指南](https://docs.nvidia.com/deeplearning/cudnn/installation/latest/windows.html) · [faster-whisper 依赖](https://github.com/SYSTRAN/faster-whisper#requirements)
- 「自动」模式优先启用 CUDA，若运行库缺失或推理报错会自动回退至 CPU；手动指定「CUDA」时失败会明确报错，不会静默降级。

## 插件仓库与热更新

客户端内置类似 CloudStream 的插件仓库管理机制，无需重新打包 EXE 即可添加新片源或修复站点改版：

- **浏览与更新**：打开顶栏「片源管理」→ 切换到「插件仓库」页签，可浏览官方或自定义仓库的插件列表，支持按名称/分类筛选、一键安装、单个更新、全部更新和卸载。安装后的插件会自动加入「已添加片源」并默认启用，卸载或移除时两边同步。
- **添加仓库（支持短代码与简写）**：在「插件仓库」顶部输入框中，可直接输入以下任意形式并点击「添加仓库」：
  - **仓库短代码**：`official`、`官方`、`cxxx`、`jav`、`phisher`、`phisherrepo`（均指向官方仓库 [plugins/repo.json](plugins/repo.json)）；
  - **GitHub 仓库简写**：如 `superwahahayue/film-library-player` 或 `作者/仓库名@分支`（自动读取 `plugins/repo.json` 或根目录 `repo.json`）；
  - **完整链接**：任意托管 `repo.json` 的 `https://` 地址。
  - 已安装插件保存在 `%LOCALAPPDATA%\FilmLibrary\plugins\`，下载时自动校验 SHA-256。
- **在另一台电脑上如何添加与同步**：
  1. **已有支持「插件仓库」的新版 EXE**：无需重新打包。打开「片源管理 → 插件仓库」，点击顶部刷新图标即可直接同步 GitHub 上最新插件列表（共 13 个），点击「安装」或「全部更新」立即生效；也可手动输入 `official` / `phisher` 或 `superwahahayue/film-library-player` 触发同步。
  2. **旧版 EXE 或从源码运行**：先在另一台电脑拉取最新代码并同步依赖后再启动或打包：
     ```powershell
     git pull origin main
     .\.venv\Scripts\python.exe -m pip install -r requirements.txt
     .\.venv\Scripts\python.exe app.py
     ```
     （如需单文件程序，再运行 `build.cmd` 或 PyInstaller 命令重新打包即可。）
- **两种插件形态**：
  1. **JSON 规则插件（`json_plugin`，推荐）**：纯配置声明 `origin`、`search_path`、`cards`/`link`/`title`/`json_items` 及可选 `regex_streams` 播放流正则，参考 [plugins/repo.json](plugins/repo.json) 和 `plugins/*.json`。
  2. **Python 脚本插件（`py_plugin`）**：暴露 `search(query, code, sdk, stopped=None)` 与 `resolve(page_url, sdk, stopped=None)`，可直接调用 [plugin_sdk.py](plugin_sdk.py) 提供的请求器、解压器与 HLS 转发能力，适合从开源 CloudStream Kotlin Provider 迁移复杂站点。

## 官方插件与内置网页片源

官方插件仓库 [plugins/repo.json](plugins/repo.json) 目前共收录 **11 个** 实测可站内解析播放的纯 Python 网页适配器（其中前 7 个已内置并在首次运行或升级后自动加入「片源管理」，4 个动漫脚本插件可在「插件仓库」一键热安装）：

- **番号检索（4 个，CXXX 适配）**：JAVHd、JavGuru、Javtiful、MissAV（「自动」识别到番号或切换「番号」模式时优先查询）。
- **综合视频（2 个，CXXX 适配）**：Eporner（官方 JSON 搜索接口 + 最高 4K/1080p MP4 多清晰度直链）、Xvideos（HLS 高清 + MP4 直链），同时支持关键词与番号搜索。
- **里番动漫（1 个，CXXX 适配）**：Hanime（`hanime1.me` 多清晰度 MP4 直链），同时支持关键词与番号搜索。
- **中字番剧（1 个，KazumiRules 适配，脚本插件）**：七色番（`7sefun`，支持中文搜索、封面海报与 1080p 直链 MP4 播放）。
- **国漫动画（3 个，Phisher Repo 适配，脚本插件）**：Donghuastream、Animekhor、Animexin（支持关键词搜索，自动解析 OK.ru 1080p / 720p 直链并已通过 PyAV 实际解码验证）。
- **中文影视与综合 MacCMS 预置源（21 个，实测可搜可播）**：见 [sources.json](sources.json)（影视/番剧：量子、红牛、魔都、360、如意、金鹰、虎牙、爱坤、无尽、淘片、猫眼、大众；综合/成人：155、杏吧、麻豆、JKun、森林、乐播、玉兔、黄色仓库、辣椒），在「片源管理」点「载入预置清单」或导入 `https://raw.githubusercontent.com/superwahahayue/film-library-player/main/sources.json` 即可使用。

- 选中结果后会自动解析站内播放线路；若站点拒绝访问或未返回直链，可点击详情栏「来源网页」在默认浏览器中打开原页面。
- 网页搜索与解析规则见 [web_catalog.py](web_catalog.py)、[web_playback.py](web_playback.py) 及 `plugins/` 目录（参考 [CXXX](https://github.com/phisher98/CXXX) 与 [Phisher Repo](https://github.com/phisher98/cloudstream-extensions-phisher) 开源适配，无需导入 `.cs3` Android 扩展包）。
- MissAV 等受保护的 HLS 流由 [hls_relay.py](hls_relay.py) 通过本机环回地址转发给 FFmpeg，并严格限制可访问的上游媒体域名；同样支持本地中文字幕。

## JSON 片源扩展

在「片源管理」中粘贴 JSON 配置并点「导入」，或粘贴托管清单地址点击「从链接导入」。MacCMS 地址也可写在同一份 `sources` 数组中（CloudStream `.cs3` 仓库使用独立格式，客户端会提示区分）。

```json
{
  "sources": [
    {
      "name": "自建片库",
      "kind": "json",
      "url": "https://media.example.org/search",
      "detail_url": "https://media.example.org/detail"
    }
  ]
}
```

- **搜索接口**：接收 GET 参数 `q`，返回 `{"items": [{"id": "42", "title": "示例影片", "code": "ABC-123"}]}`。
- **详情接口（可选）**：接收 GET 参数 `id`，返回影片对象或 `{"item": {...}}`。
- **播放地址**：可用 `play_url` 提供单个 HTTP(S) 直链，或用 `"lines": [{"name": "高清", "episodes": [{"name": "第01集", "url": "https://media.example.org/01.m3u8"}]}]` 提供多线路多剧集；可选字段包括 `year`、`category`、`note`、`description`。

## 网络与播放排查

- **片源查询失败**：在「片源管理」中可直接以红色高亮查看每个片源最近一次的失败原因，也可选中单个片源点击「检测接口」。
- **代理与 HTTPS 回退**：搜索与网页线路请求自动读取 Windows 系统代理（确认系统代理指向代理客户端实际监听端口）；未指定端口的普通 HTTP 目录接口失败时会自动回退尝试同地址 HTTPS。若节点延迟低但播放仍慢，可切换节点或接手机热点对比，区分本地宽带与代理侧问题。
- **HTTP 403 / 404**：403 通常表示上游拒绝请求或触发浏览器验证，404 表示播放地址失效（点播剧集会自动尝试同集换源）。

## Android 客户端（幕影 APK）

仓库内置原生 Android 客户端工程（[android/](android/)，基于 Kotlin + Jetpack Compose + Media3 ExoPlayer），与桌面端共享品牌视觉（暗夜暖金「Y」图标）、MacCMS / JSON 片源格式及官方 [plugins/repo.json](plugins/repo.json) 仓库，并支持封面海报、剧集网格、自定义 `Referer` 硬解播放、倍速、外挂 `.srt/.vtt` 字幕与系统下载。

- 修改 Android 工程并推送到 `main` 后，[GitHub Actions 工作流](.github/workflows/android-apk.yml) 会自动打包。也可在 **Actions → Build Muvio Android APK** 手动运行，完成后从 **Artifacts** 下载 `Muvio-android.apk`。
- **本机构建**（需安装 JDK 17 与 Android SDK）：
  ```powershell
  cd android
  gradle assembleRelease
  ```
  产物位于 `android\app\build\outputs\apk\release\app-release.apk`。

Android 安装时会加入普通影视接口，升级时会按地址补入缺少的默认源并保留已有设置。在「下载」页可暂停、继续和播放已完成的任务。新版下载保存在应用的离线缓存中，HLS 会保存播放清单和分片。旧版若只下载了 HLS 清单，可在下载页重新下载。

横屏播放时顶部栏随播放控件收起，轻点画面即可再次显示。播放画面左侧上下滑调节亮度，右侧上下滑调节媒体音量。对支持拖动进度的视频，长按左侧连续快退，长按右侧连续快进，松手停止。退出播放页时恢复进入前的窗口亮度。

## Windows 播放内核

按 Ctrl+I 检查当前内核、解码状态和缓冲时间。默认使用 libmpv 的自动硬件解码选择与软件回退，音画同步跟随音频时钟。播放输出直接写入 Qt 的图像缓冲区，最高输出 1920×1080。硬件解码与画面合成是两个步骤，当前仍在 CPU 上做色彩转换和缩放。网络预读目标 25 秒，前向上限 96 MiB。可在启动前临时设置环境变量 `VESPER_ENGINE=pyav` 以比较旧播放路径。

构建脚本从 [shinchiro 的 Windows x64 发布页](https://github.com/shinchiro/mpv-winbuild-cmake/releases/tag/20261210) 获取固定版本开发包，在解压前核对 SHA-256。运行时 DLL 随 EXE 一起打包，不需要在用户系统另装 mpv。项目不提交开发包或 DLL。构建来源和依赖信息见 [mpv-winbuild-cmake](https://github.com/shinchiro/mpv-winbuild-cmake)，播放器源码见 [mpv afd386480c](https://github.com/mpv-player/mpv/tree/afd386480c)。

## 从源码运行

支持 Windows x64（已在 Python 3.10 与 Python 3.12 下验证），建议在独立虚拟环境中安装依赖：

```powershell
.\fetch-mpv.ps1
python -m venv .venv
.\.venv\Scripts\python.exe -m pip install -r requirements.txt
.\.venv\Scripts\python.exe app.py
```

运行单元测试：

```powershell
.\.venv\Scripts\python.exe -m unittest discover -s tests -v
```

## Windows 播放操作

- 播放时仍可搜索、清空搜索和查看其他影片简介。确认切换后进入新影片的选集页。
- 选集后，后台最多同时检测两个候选片源。列表中的秒数是从打开媒体到成功解出首帧的耗时。检测会占用少量额外流量，结果在当前会话内参考五分钟。
- “一键换源”优先尝试起播快的同集片源。手动换源时原画面会暂停，等新画面就绪后恢复原来的播放或暂停状态。按“取消”可保留原片源。未识别的集名按文字匹配，缺集不会跳到其他集。
- 进度条悬停约 220 毫秒后请求缩略图。此功能要求媒体支持随机读取，无法提取画面时仍显示时间。
- 轻按 → 快进 10 秒，播放时长按 → 临时加速至至少 2 倍，松开恢复原速。P 切换置顶小窗，小窗大小和位置在本次运行中保留。
- Ctrl+I 打开播放信息。媒体接收速度优先读取播放器缓存速度，缺失时按媒体读取位置变化估算，缓冲充足或暂停时可能显示零。这里也可以配置自动跳过片头和片尾，默认关闭。开启后只作用于时长至少 10 分钟的多集内容，按设置的固定秒数跳过，片尾结束后遵循连播设置。
- 新观看记录在本地保存线路和集数。旧版记录仍使用原播放地址。清空记录会同时清除续播进度。

打包后可执行 `dist\Vesper.exe --check-playback 本地视频路径`，使用临时设置验证解码和缩略图。退出码 0 表示通过，2 表示文件不存在，3 表示解码错误，4 表示超时。

## 构建单文件 EXE

```powershell
.\.venv\Scripts\python.exe -m pip install -r requirements.txt
.\.venv\Scripts\python.exe -m pip install pyinstaller==6.22.3
.\.venv\Scripts\python.exe -m PyInstaller --noconfirm FilmLibrary.spec
```

也可直接双击 [build.cmd](build.cmd) 打包；构建完成后运行 `dist\Vesper.exe` 或 [start.cmd](start.cmd) 即可使用（成品无需安装 Python）。

### 打包与分发注意事项

- **先同步依赖再打包**：拉取更新后务必先执行 `pip install -r requirements.txt`，确保 `beautifulsoup4`、`ctranslate2`、`faster-whisper`、`sentencepiece` 等依赖齐全，否则打包后会在启动或调用网页检索/字幕时缺少模块。
- **关闭运行中的程序**：重新打包前请先关闭正在运行的 `Vesper.exe`（或旧版 `FilmLibrary.exe`），避免输出文件被占用导致覆盖失败。
- **打包后独立实测**：仅在源码环境验证无法暴露便携包缺失 DLL、QML 插件或 OpenSSL 证书策略文件（如 `codex-rejected-cas.pem`）的问题；打包完成后应直接运行 `dist\Vesper.exe` 检查一次搜索与播放。
- **体积、启动耗时与便携目录**：单文件 EXE 约 200 MB，首次启动解压运行时需数秒属正常现象。985 MB 字幕模型不打进 EXE；跨机离线分发时，可将完整的 `subtitle-models` 目录（以及可选的 CUDA 12 / cuDNN 9 `cuda` 目录）放在 `Vesper.exe` 同级目录。

本机配置文件位于 `%LOCALAPPDATA%\FilmLibrary\settings.json`（保留原目录，升级不丢失片源、记录与已下载模型）。
