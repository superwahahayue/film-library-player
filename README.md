# 片库播放器

支持自定义片源、跨源搜索和同集自动换源的 Windows 桌面播放器。界面使用 Qt Quick Controls，视频由 FFmpeg 解码，声音通过 Windows 音频设备输出。

![片库播放器界面](preview.png)

## 使用

1. 点击「片源管理」，粘贴清单，或点击「载入已提供的清单」使用预置地址，再点击「导入」。可以选中片源后启用、停用、移除或检测接口。
2. 在搜索框输入片名或番号，例如 `ABC-123`、`abc123` 或 `FC2-PPV-123456`。也可手动切换「片名」和「番号」。番号按完整编号匹配并合并多源结果。选择结果后可切换片源、线路和剧集，再点「播放正片」。遇到 HTTP 404 时，播放器会刷新原地址，并尝试同一集的备用线路。
3. 「打开文件」支持本地视频。「播放链接」接受 HTTP 或 HTTPS 视频直链和 HLS 清单。按 F11 切换全屏，Esc 退出。全屏播放时，移动鼠标可唤回隐藏的控制栏。
4. 点击视频区右上角的「关闭视频」可清空画面和影片详情，左侧搜索结果仍可选。播放器在本机保存片源、音量和点播续播进度。

## 本地中文字幕

播放视频后，点击控制栏的「字幕」，选择原声音轨语言和推理设备，再点击「生成字幕」。播放器读取当前线路的音轨，先转写并翻译当前播放位置所在的 30 秒片段，再在后台向前处理。等待首段时可以用播放按钮提前继续观看。字幕按视频地址、版本和原声语言缓存在本机，关闭字幕会停止生成。

首次使用从 Hugging Face 下载约 985 MB 的模型（如需使用镜像，可设置环境变量 `HF_ENDPOINT`）。音频和字幕翻译在本机完成。模型默认保存在 `%LOCALAPPDATA%\FilmLibrary\subtitle-models`，译文保存在 `subtitle-cache`。迁移到另一台电脑时，可把完整的 `subtitle-models` 目录放在 EXE 旁边，也可用 `FILMLIBRARY_MODELS_DIR` 指定模型目录。语音识别使用 [faster-whisper Small](https://huggingface.co/Systran/faster-whisper-small)，翻译使用 [Meta M2M100 418M](https://huggingface.co/facebook/m2m100_418M) 的 [CTranslate2 INT8 转换版](https://huggingface.co/mydubber-org/m2m100-418M-ct2-int8)。

### NVIDIA CUDA 加速

- Intel 核显电脑可使用「自动」或「CPU」，转写和翻译使用 CPU INT8。
- RTX 4070 Ti 等 NVIDIA 电脑需要支持 CUDA 12 的 NVIDIA 驱动、CUDA 12 的 cuBLAS 和 cuDNN 9。安装后重新启动客户端，在「推理设备」选择「CUDA（NVIDIA）」。两步推理都会使用 CUDA。Windows 客户端会查找系统 `PATH`、`CUDA_PATH`、`CUDNN_PATH` 以及 EXE 旁的 `cuda` 目录。[CUDA 12.x 下载](https://developer.nvidia.com/cuda-toolkit-archive) · [cuDNN 安装指南](https://docs.nvidia.com/deeplearning/cudnn/installation/latest/windows.html) · [faster-whisper 依赖](https://github.com/SYSTRAN/faster-whisper#requirements)
- 「自动」优先使用可用的 CUDA，遇到运行库缺失或 CUDA 推理失败会改用 CPU。手动指定「CUDA」时，设备初始化失败会显示错误。字幕面板会显示本次生成使用的设备或已缓存字幕。

支持 MacCMS 风格的 JSON 和 XML 目录接口，以及 TVBox `type=1` JSON 源。片名搜索以完整片名和年份合并结果。番号检索需要启用的片源能按编号返回结果，并在编号字段或标题中带有该编号。

## JSON 片源扩展

在「片源管理」中粘贴配置后点击「导入」，或粘贴托管清单的 HTTP(S) 地址后点击「从清单链接导入」。原有 MacCMS 地址也可以放在同一份 `sources` 清单中。客户端读取本项目定义的 JSON 配置，CloudStream 的 `.cs3` 扩展和仓库清单使用独立格式。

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

搜索接口接收 GET 参数 `q`，返回 `{"items": [{"id": "42", "title": "示例影片", "code": "ABC-123"}]}`。可选的详情接口接收 GET 参数 `id`，返回影片对象或 `{"item": {...}}`，其中 `id` 与搜索结果相同。

搜索或详情响应可用 `play_url` 提供 HTTP(S) 正片地址。多线路可用 `"lines": [{"name": "高清", "episodes": [{"name": "第01集", "url": "https://media.example.org/01.m3u8"}]}]`。其他可选字段包括 `year`、`category`、`note` 和 `description`。

## 从源码运行

已在 Windows x64 和 Python 3.10 下验证。

```powershell
python -m pip install -r requirements.txt
python app.py
```

## 构建单文件 EXE

```powershell
python -m pip install pyinstaller==6.22.3
python -m PyInstaller --noconfirm FilmLibrary.spec
```

运行生成的 `dist/FilmLibrary.exe`。

本机设置位于 `%LOCALAPPDATA%\FilmLibrary\settings.json`。
