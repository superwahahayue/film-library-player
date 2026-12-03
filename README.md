# 片库播放器

支持自定义片源、跨源搜索和同集自动换源的 Windows 桌面播放器。界面使用 Qt Quick Controls，视频由 FFmpeg 解码，声音通过 Windows 音频设备输出。

![片库播放器界面](preview.png)

## 使用

1. 点击「片源管理」，粘贴清单，或点击「载入已提供的清单」使用预置地址，再点击「导入」。可以选中片源后启用、停用、移除或检测接口。
2. 在搜索框输入片名或番号，例如 `ABC-123`、`abc123` 或 `FC2-PPV-123456`。也可手动切换「片名」和「番号」。番号按完整编号匹配并合并多源结果。选择结果后可切换片源、线路和剧集，再点「播放正片」。遇到 HTTP 404 时，播放器会刷新原地址，并尝试同一集的备用线路。
3. 「打开文件」支持本地视频。「播放链接」接受 HTTP 或 HTTPS 视频直链和 HLS 清单。按 F11 切换全屏，Esc 退出。全屏播放时，移动鼠标可唤回隐藏的控制栏。
4. 点击视频区右上角的「关闭视频」可清空画面和影片详情，左侧搜索结果仍可选。播放器在本机保存片源、音量和点播续播进度。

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
