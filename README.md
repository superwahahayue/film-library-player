# 片库播放器

支持自定义片源、跨源搜索和同集自动换源的 Windows 桌面播放器。界面使用 Qt Quick Controls，视频由 FFmpeg 解码，声音通过 Windows 音频设备输出。

![片库播放器界面](preview.png)

## 使用

1. 点击「片源管理」，粘贴清单，或点击「载入已提供的清单」使用预置地址，再点击「导入」。可以选中片源后启用、停用、移除或检测接口。
2. 在搜索框输入片名或番号，例如 `ABC-123`、`abc123` 或 `FC2-PPV-123456`。也可手动切换「片名」和「番号」。番号按完整编号匹配并合并多源结果。选择结果后可切换片源、线路和剧集，再点「播放正片」。遇到 HTTP 404 时，播放器会刷新原地址，并尝试同一集的备用线路。
3. 「打开文件」支持本地视频。「播放链接」接受 HTTP 或 HTTPS 视频直链和 HLS 清单。按 F11 切换全屏，Esc 退出。全屏播放时，移动鼠标可唤回隐藏的控制栏。
4. 点击视频区右上角的「关闭视频」可清空画面和影片详情，左侧搜索结果仍可选。播放器在本机保存片源、音量和点播续播进度。

支持 MacCMS 风格的 JSON 和 XML 目录接口，以及 TVBox `type=1` JSON 源。片名搜索以完整片名和年份合并结果。番号检索需要启用的片源能按编号返回结果，并在编号字段或标题中带有该编号。

## 内置网页片源

「自动」识别到番号时，或选择「番号」模式时，会同时查询 JAVHd、JavGuru、Javtiful、MissAV、SuperJav 和 Vlxx。六个来源会在首次运行此版本时加入「片源管理」，可以单独停用或移除。普通片名搜索仍由 MacCMS 和自定义 JSON 片源提供。

选中结果后，播放器会尝试获取线路，加载完成后可点「播放正片」。同一个番号有多个来源时，可以在详情底部切换；如果站点拒绝访问或没有返回可用线路，可点「来源网页」查看。网页适配器参考 [CXXX 扩展](https://github.com/phisher98/CXXX) 的搜索与线路接口，播放器直接运行 Python 适配器，无需导入 CloudStream 的扩展包。

最近一次验证中，MissAV 在最终 EXE 中成功站内播放，Javtiful 通过了实际视频解码测试。JAVHd 能取到线路，但媒体服务器返回 HTTP 403；JavGuru、SuperJav 和 Vlxx 的在线查询遇到 HTTP 403 或 404。上述状态会随站点和网络变化。

网页搜索规则在 [web_catalog.py](web_catalog.py)，播放线路解析在 [web_playback.py](web_playback.py)。MissAV 使用的部分 HLS 流由 [hls_relay.py](hls_relay.py) 转发给 FFmpeg。转发服务只在播放期间监听本机环回地址，并限制可访问的上游媒体域名。

## 网络和播放排查

- 如果显示「所有片源查询失败」，先在「片源管理」查看本次请求的错误，或选中来源点「检测接口」。少数来源报错时，可以先尝试已返回结果的来源。
- 搜索和网页线路请求会读取当前系统代理。未指定端口的普通 HTTP 目录接口失败时，播放器会尝试同地址的 HTTPS 接口。使用代理客户端时，确认系统代理指向客户端实际监听的端口，再重试。
- 番号能命中但线路为空，通常是上游没有给出可用的视频地址，或者要求浏览器验证。HTTP 403 表示请求被拒绝，HTTP 404 表示对应资源地址不可用。
- 节点延迟低但打开网页或播放仍慢时，用同一个外网下载地址比较不同节点的实际速度。换节点仍慢，可以用同一台电脑接手机热点再测，以区分本地宽带路径和代理侧问题。国内直连网站的速度无法代表代理转发的视频 CDN。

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

Windows x64。上游版本使用 Python 3.10 验证；本次新增功能及单文件 EXE 使用 Python 3.12 验证。建议在项目目录创建独立环境，再安装依赖。

```powershell
python -m venv .venv
.\.venv\Scripts\python.exe -m pip install -r requirements.txt
.\.venv\Scripts\python.exe app.py
```

## 构建单文件 EXE

```powershell
.\.venv\Scripts\python.exe -m pip install pyinstaller==6.22.3
.\.venv\Scripts\python.exe -m PyInstaller --noconfirm FilmLibrary.spec
```

也可以在安装依赖及打包工具后双击 `build.cmd`。构建完成后直接双击 `dist\FilmLibrary.exe`，或运行项目目录下的 `start.cmd`。成品无需安装 Python。重新打包前先关闭正在运行的 EXE。

Windows 打包配置优先使用当前 Python 的 OpenSSL DLL。如果运行时提供 Codex 的证书策略文件 `codex-rejected-cas.pem`，也会一并打包，否则该运行时在 EXE 内初始化 HTTPS 时可能报找不到文件。交付前应从 `dist` 启动最终 EXE，实际检查一次片名搜索和视频播放。只在源码环境中测试无法发现便携包缺少运行时文件的问题。

本机设置位于 `%LOCALAPPDATA%\FilmLibrary\settings.json`。
