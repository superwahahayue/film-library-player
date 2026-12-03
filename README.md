# 片库播放器

支持自定义片源、跨源搜索和同集自动换源的 Windows 桌面播放器。界面使用 Qt Quick Controls，视频由 FFmpeg 解码，声音通过 Windows 音频设备输出。

![片库播放器界面](preview.png)

## 使用

1. 点击「播放演示」，检查画面、声音、暂停、进度条和全屏。演示视频内置，离线也能播放。全屏播放时，鼠标停留一会儿，控制栏会淡出，移动鼠标即可唤回。
2. 点击「片源管理」，粘贴清单，或点击「载入已提供的清单」使用预置地址，再点击「导入」。可以选中片源后启用、停用、移除或检测接口。
3. 搜索片名后选择结果，可在右侧选择片源、线路和剧集，再点「播放正片」。遇到播放地址返回 HTTP 404 时，播放器会刷新原地址，并尝试搜索结果中同一部、同一集的备用线路。
4. 「打开文件」支持本地视频。「播放链接」接受 HTTP 或 HTTPS 视频直链和 HLS 清单。按 F11 切换全屏，Esc 退出。播放器在本机保存片源、音量和点播续播进度。

支持 MacCMS 风格的 JSON 和 XML 目录接口，以及 TVBox `type=1` JSON 源。采用完整片名和年份合并搜索结果。同名片有不同年份时各自显示。TVBox 的 Spider/JAR 规则、需要登录或 DRM 的播放网页属于另一类接入方式。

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
