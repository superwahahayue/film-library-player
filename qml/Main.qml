import QtQuick
import QtQuick.Window
import QtQuick.Controls.Basic
import QtQuick.Dialogs
import QtQuick.Effects
import QtQuick.Layouts

ApplicationWindow {
    id: window
    objectName: "filmWindow"
    title: "Vesper"
    visible: true
    width: Math.min(1300, Screen.desktopAvailableWidth - 44)
    height: Math.min(820, Screen.desktopAvailableHeight - 55)
    minimumWidth: miniMode ? 320 : 880
    minimumHeight: miniMode ? 180 : 590
    flags: miniMode
           ? (Qt.Window | Qt.FramelessWindowHint | Qt.WindowStaysOnTopHint)
           : (Qt.Window | Qt.FramelessWindowHint)
    color: Theme.canvas
    font.family: Theme.family
    font.pixelSize: 13
    palette.text: Theme.text
    palette.windowText: Theme.text
    palette.window: Theme.panel
    palette.base: Theme.canvas
    palette.button: Theme.elevated
    palette.highlight: Theme.selected
    palette.highlightedText: Theme.text

    readonly property bool theater: visibility === Window.FullScreen
    property bool miniMode: false
    readonly property bool playerKeys: !searchField.activeFocus && !sourceSheet.opened && !linkDialog.opened
        && !subtitleDialog.opened && !downloadDialog.opened && !dlnaDialog.opened && !confirmDialog.opened
        && !playbackPanel.opened && !episodeDrawerOpen && !library.media.switching
    property rect miniBounds: Qt.rect(0, 0, 0, 0)
    readonly property bool compactPlayer: theater || miniMode
    property rect normalBounds: Qt.rect(120, 80, 1200, 760)
    property bool wasMaximized: false
    property int aspectMode: 0
    readonly property var aspectLabels: ["适应", "铺满", "拉伸", "16:9", "4:3"]
    property bool episodeDrawerOpen: false
    property bool skipIntroDismissed: false
    property bool hudAwake: false
    property point hudPointer: Qt.point(-1, -1)
    property int previousVolume: 75
    property string toastText: ""
    property string hudBadgeText: ""
    property string hudBadgeIcon: ""
    property real hudBadgeRatio: -1
    property real opening: 0

    function cycleAspectMode() {
        aspectMode = (aspectMode + 1) % aspectLabels.length
        showHud("aspect", "画面比例 · " + aspectLabels[aspectMode])
    }

    function toggleMiniMode() {
        if (miniMode) {
            miniBounds = Qt.rect(x, y, width, height)
            miniMode = false
            if (wasMaximized) {
                showMaximized()
            } else {
                showNormal()
                width = Math.max(880, normalBounds.width)
                height = Math.max(590, normalBounds.height)
                x = normalBounds.x
                y = normalBounds.y
            }
            syncHudForMedia()
        } else {
            if (library.media.state === "idle") return
            if (theater) showNormal()
            wasMaximized = visibility === Window.Maximized
            if (!wasMaximized) {
                normalBounds = Qt.rect(x, y, width, height)
            }
            showNormal()
            miniMode = true
            width = miniBounds.width || 440
            height = miniBounds.height || 248
            x = miniBounds.width ? miniBounds.x : Screen.virtualX + Math.max(20, Screen.desktopAvailableWidth - width - 28)
            y = miniBounds.height ? miniBounds.y : Screen.virtualY + Math.max(20, Screen.desktopAvailableHeight - height - 36)
            wakeHud()
            showHud("pip", "置顶小窗播放")
        }
    }

    function showHud(icon, label, ratio) {
        hudBadgeIcon = icon
        hudBadgeText = label
        hudBadgeRatio = (ratio === undefined || ratio === null) ? -1 : Number(ratio)
        hudBadgeTimer.restart()
        if (stageHover.hovered || window.theater) wakeHud()
    }

    function timeText(seconds) {
        const value = Math.max(0, Math.floor(seconds))
        const hours = Math.floor(value / 3600)
        const minutes = Math.floor(value / 60) % 60
        const remainder = value % 60
        return (hours ? hours + ":" : "") + ("0" + minutes).slice(-2) + ":" + ("0" + remainder).slice(-2)
    }

    function toggleMaximized() {
        if (visibility === Window.Maximized) showNormal()
        else showMaximized()
    }

    function toggleTheater() {
        if (miniMode) {
            toggleMiniMode()
        }
        if (theater) {
            if (wasMaximized) showMaximized()
            else showNormal()
            syncHudForMedia()
        } else {
            wasMaximized = visibility === Window.Maximized
            showFullScreen()
            wakeHud()
        }
    }

    function wakeHud() {
        hudAwake = true
        if (library.media.state === "playing") hudTimer.restart()
        else hudTimer.stop()
    }

    function syncHudForMedia() {
        if (library.media.state === "playing") {
            if (stageHover.hovered || controlsHover.hovered || closeHover.hovered || progress.pressed || volumeSlider.pressed) {
                hudAwake = true
                hudTimer.restart()
            } else {
                hudTimer.stop()
                hudAwake = false
            }
        } else {
            hudTimer.stop()
            hudAwake = true
        }
    }

    function observePointer(position) {
        if (Math.abs(position.x - hudPointer.x) + Math.abs(position.y - hudPointer.y) >= 1) {
            hudPointer = position
            wakeHud()
        }
    }

    function submitSearch() {
        const modes = library.adultMode ? ["auto", "title", "code"] : ["auto", "title"]
        const picked = modes[Math.max(0, Math.min(modes.length - 1, searchMode.currentIndex))]
        if (library.runSearch(searchField.text, picked))
            searchResults.forceActiveFocus()
    }

    function requestSelectFilm(key, title) {
        const activePlayback = ["playing", "paused", "loading"].includes(library.media.state)
        if (activePlayback) {
            if (key === library.selection.key) { window.wakeHud(); return }
            const details = library.inspectFilm(key)
            const summary = [details.meta, (details.description || "").slice(0, 140),
                             "片源  " + (details.providers || "").slice(0, 72)].filter(Boolean).join("\n")
            confirmDialog.ask(details.title || title, summary + "\n\n确认后停止当前播放，进入选集。",
                "切换影片", function() { library.stopPlayback(); library.selectFilm(key) }, false)
            return
        }
        if (["error", "ended"].includes(library.media.state)) {
            library.stopPlayback()
        }
        library.selectFilm(key)
    }

    Component.onCompleted: openAnimation.start()
    NumberAnimation { id: openAnimation; target: window; property: "opening"; from: 0; to: 1; duration: 360; easing.type: Easing.OutCubic }
    Timer {
        id: hudTimer
        interval: 2200
        onTriggered: {
            if (progress.pressed || volumeSlider.pressed || controlsHover.hovered || closeHover.hovered) restart()
            else window.hudAwake = false
        }
    }
    Timer { id: toastTimer; interval: 3400; onTriggered: window.toastText = "" }
    Timer { id: hudBadgeTimer; interval: 850; onTriggered: { window.hudBadgeText = ""; window.hudBadgeIcon = ""; window.hudBadgeRatio = -1 } }
    Connections {
        target: library
        function onNotice(message) { window.toastText = message; toastTimer.restart() }
        function onMediaChanged() {
            window.syncHudForMedia()
            if (library.media.state === "loading" || library.media.state === "idle") {
                window.skipIntroDismissed = false
                if (library.media.state === "idle") window.episodeDrawerOpen = false
            }
        }
    }

    Shortcut { sequence: "Ctrl+K"; enabled: !window.compactPlayer && !sourceSheet.opened && !linkDialog.opened && !subtitleDialog.opened && !downloadDialog.opened && !dlnaDialog.opened; onActivated: searchField.forceActiveFocus() }
    Shortcut { sequence: "Ctrl+O"; onActivated: fileDialog.open() }
    Shortcut { sequence: "Ctrl+L"; onActivated: linkDialog.open() }
    Shortcut { sequence: "F11"; onActivated: window.toggleTheater() }
    Shortcut {
        sequence: "Esc"
        enabled: (window.episodeDrawerOpen || window.theater || window.miniMode) && !sourceSheet.opened && !linkDialog.opened && !subtitleDialog.opened && !downloadDialog.opened && !dlnaDialog.opened
        onActivated: {
            if (window.episodeDrawerOpen) window.episodeDrawerOpen = false
            else if (window.miniMode) window.toggleMiniMode()
            else window.toggleTheater()
        }
    }
    Shortcut {
        sequence: "P"
        enabled: !searchField.activeFocus && !sourceSheet.opened && !linkDialog.opened && !subtitleDialog.opened && !downloadDialog.opened && !dlnaDialog.opened
        onActivated: window.toggleMiniMode()
    }
    Shortcut {
        sequence: "A"
        enabled: !searchField.activeFocus && ["playing", "paused"].includes(library.media.state)
        onActivated: window.cycleAspectMode()
    }
    Shortcut {
        sequence: "S"
        enabled: !searchField.activeFocus && ["playing", "paused"].includes(library.media.state) && library.media.duration > 120
        onActivated: { library.seek(Math.max(library.position, library.media.intro || 85)); window.skipIntroDismissed = true; window.showHud("next", "已跳过片头 +85s") }
    }
    Shortcut {
        sequence: "["
        enabled: !searchField.activeFocus && ["playing", "paused"].includes(library.media.state)
        onActivated: library.adjustSubtitleOffset(-0.5)
    }
    Shortcut {
        sequence: "]"
        enabled: !searchField.activeFocus && ["playing", "paused"].includes(library.media.state)
        onActivated: library.adjustSubtitleOffset(0.5)
    }
    Shortcut {
        sequence: "Space"
        enabled: !searchField.activeFocus && !searchResults.activeFocus && !sourceSheet.opened && !linkDialog.opened && !subtitleDialog.opened && !downloadDialog.opened
                 && ["playing", "paused", "ended"].includes(library.media.state)
        onActivated: {
            const nextPaused = library.media.state === "playing"
            library.togglePause()
            window.showHud(nextPaused ? "pause" : "play", nextPaused ? "已暂停" : "继续播放")
        }
    }
    Shortcut {
        sequence: "Left"
        enabled: !searchField.activeFocus && !searchResults.activeFocus && !sourceSheet.opened && !linkDialog.opened && !subtitleDialog.opened && !downloadDialog.opened
                 && ["playing", "paused"].includes(library.media.state)
        onActivated: { library.seekBy(-10); window.showHud("replay", "-10s") }
    }
    Shortcut {
        sequence: "Ctrl+I"
        enabled: !window.miniMode && library.media.state !== "idle"
        onActivated: playbackPanel.opened ? playbackPanel.close() : playbackPanel.open()
    }
    Shortcut {
        sequence: "Up"
        enabled: !searchField.activeFocus && !searchResults.activeFocus && !sourceSheet.opened && !linkDialog.opened && !subtitleDialog.opened && !downloadDialog.opened
                 && ["playing", "paused"].includes(library.media.state)
        onActivated: {
            const nextVol = Math.min(200, library.volume + 5)
            library.setVolume(nextVol)
            window.showHud(nextVol > 0 ? "volume" : "mute", (nextVol > 100 ? "增益 " : "音量 ") + nextVol + "%", nextVol / 200.0)
        }
    }
    Shortcut {
        sequence: "Down"
        enabled: !searchField.activeFocus && !searchResults.activeFocus && !sourceSheet.opened && !linkDialog.opened && !subtitleDialog.opened && !downloadDialog.opened
                 && ["playing", "paused"].includes(library.media.state)
        onActivated: {
            const nextVol = Math.max(0, library.volume - 5)
            library.setVolume(nextVol)
            window.showHud(nextVol > 0 ? "volume" : "mute", "音量 " + nextVol + "%", nextVol / 200.0)
        }
    }
    Shortcut {
        sequence: "M"
        enabled: !searchField.activeFocus && !searchResults.activeFocus && !sourceSheet.opened && !linkDialog.opened && !subtitleDialog.opened && !downloadDialog.opened
                 && ["playing", "paused"].includes(library.media.state)
        onActivated: {
            if (library.volume) {
                window.previousVolume = library.volume
                library.setVolume(0)
                window.showHud("mute", "已静音", 0)
            } else {
                library.setVolume(window.previousVolume)
                window.showHud("volume", "音量 " + window.previousVolume + "%", window.previousVolume / 200.0)
            }
        }
    }

    FileDialog {
        id: fileDialog
        objectName: "videoFileDialog"
        title: "打开本地视频"
        nameFilters: ["视频文件 (*.mp4 *.mkv *.mov *.webm *.avi *.flv *.ts *.m3u8 *.mpg *.mpeg)", "所有文件 (*)"]
        onAccepted: library.openFile(selectedFile)
    }
    Overlay.modal: Rectangle {
        color: "#b307080c"
        Behavior on opacity { NumberAnimation { duration: Theme.reveal } }
    }
    SourceSheet { id: sourceSheet; parent: Overlay.overlay }
    LinkDialog { id: linkDialog; parent: Overlay.overlay }
    SubtitleDialog { id: subtitleDialog; parent: Overlay.overlay }
    DownloadDialog { id: downloadDialog; parent: Overlay.overlay }
    DlnaDialog { id: dlnaDialog; parent: Overlay.overlay }
    PlaybackPanel { id: playbackPanel; parent: Overlay.overlay }
    ConfirmDialog { id: confirmDialog; parent: Overlay.overlay }

    ColumnLayout {
        anchors.fill: parent
        spacing: 0

        Rectangle {
            id: topBar
            visible: !window.compactPlayer
            Layout.fillWidth: true
            Layout.preferredHeight: 52
            color: Theme.canvas
            opacity: window.opening
            MouseArea {
                property point pressedAt
                property bool moving: false
                anchors.fill: parent
                acceptedButtons: Qt.LeftButton
                onPressed: mouse => { pressedAt = Qt.point(mouse.x, mouse.y); moving = false }
                onPositionChanged: mouse => {
                    if (pressed && !moving && Math.abs(mouse.x - pressedAt.x) + Math.abs(mouse.y - pressedAt.y) > 5) {
                        moving = true
                        library.moveWindow()
                    }
                }
                onDoubleClicked: window.toggleMaximized()
            }
            RowLayout {
                anchors.fill: parent
                anchors.leftMargin: 20
                anchors.rightMargin: 0
                spacing: 8
                Image {
                    Layout.preferredWidth: 26; Layout.preferredHeight: 26
                    source: library.logoUrl
                    sourceSize.width: 64
                    sourceSize.height: 64
                    fillMode: Image.PreserveAspectFit
                    smooth: true
                    mipmap: true
                }
                Text {
                    text: "Vesper"
                    color: Theme.text
                    font.family: Theme.family
                    font.pixelSize: 17
                    font.weight: Font.DemiBold
                    font.letterSpacing: 0.5
                    Layout.alignment: Qt.AlignVCenter
                }
                Item { Layout.fillWidth: true }
                MotionButton {
                    objectName: "adultModeToggle"
                    touch: 34
                    text: library.adultMode ? "完整模式" : "普通模式"
                    appearance: "quiet"
                    activeDot: library.adultMode
                    hint: library.adultMode
                          ? "当前已解锁全部片源与番号检索（点击切回普通模式）"
                          : "当前仅检索常规影视与动漫片源（点击切至完整模式）"
                    onClicked: library.setAdultMode(!library.adultMode)
                }
                MotionButton { objectName: "manageSources"; touch: 34; text: "片源管理"; iconName: "layers"; appearance: "quiet"; onClicked: sourceSheet.open() }
                MotionButton {
                    objectName: "manageDownloads"
                    touch: 34
                    text: library.activeDownloadCount > 0 ? "下载 (" + library.activeDownloadCount + ")" : "下载管理"
                    iconName: "download"
                    appearance: "quiet"
                    activeDot: library.activeDownloadCount > 0
                    hint: "查看下载进度与已保存视频"
                    onClicked: downloadDialog.open()
                }
                Rectangle { Layout.preferredWidth: 1; Layout.preferredHeight: 16; Layout.leftMargin: 2; Layout.rightMargin: 2; color: Theme.line }
                MotionButton { touch: 34; iconName: "folder"; hint: "打开本地视频 (Ctrl+O)"; appearance: "quiet"; onClicked: fileDialog.open() }
                MotionButton { touch: 34; iconName: "link"; hint: "播放链接 (Ctrl+L)"; appearance: "quiet"; onClicked: linkDialog.open() }
                Rectangle { Layout.preferredWidth: 1; Layout.preferredHeight: 16; Layout.leftMargin: 4; Layout.rightMargin: 4; color: Theme.line }
                RowLayout {
                    spacing: 0
                    Layout.fillHeight: true
                    MotionButton {
                        Layout.preferredWidth: 46; Layout.fillHeight: true
                        touch: 52; cornerRadius: 0; appearance: "quiet"; iconName: "minimize"; hint: "最小化"
                        onClicked: window.showMinimized()
                    }
                    MotionButton {
                        Layout.preferredWidth: 46; Layout.fillHeight: true
                        touch: 52; cornerRadius: 0; appearance: "quiet"
                        iconName: window.visibility === Window.Maximized ? "restore" : "maximize"
                        hint: window.visibility === Window.Maximized ? "还原" : "最大化"
                        onClicked: window.toggleMaximized()
                    }
                    MotionButton {
                        Layout.preferredWidth: 46; Layout.fillHeight: true
                        touch: 52; cornerRadius: 0; appearance: "close"; iconName: "close"; hint: "关闭播放器"
                        onClicked: window.close()
                    }
                }
            }
        }

        RowLayout {
            id: workspace
            Layout.fillWidth: true
            Layout.fillHeight: true
            Layout.leftMargin: window.compactPlayer ? 0 : 12
            Layout.rightMargin: window.compactPlayer ? 0 : 16
            Layout.topMargin: window.compactPlayer ? 0 : 2
            Layout.bottomMargin: window.compactPlayer ? 0 : 16
            spacing: window.compactPlayer ? 0 : 12
            opacity: window.opening
            transform: Translate { y: 10 * (1 - window.opening) }

            Rectangle {
                id: sidebar
                visible: !window.compactPlayer
                Layout.fillHeight: true
                Layout.preferredWidth: window.width < 1050 ? 286 : 322
                color: Theme.rail
                radius: Theme.radiusLg
                border.color: Theme.line

                ColumnLayout {
                    anchors.fill: parent
                    anchors.leftMargin: 12
                    anchors.rightMargin: 10
                    anchors.topMargin: 12
                    anchors.bottomMargin: 10
                    spacing: 10
                    RowLayout {
                        Layout.fillWidth: true
                        Layout.leftMargin: 2
                        Text { text: "搜索片库"; color: Theme.text; font.family: Theme.family; font.pixelSize: 17; font.weight: Font.DemiBold }
                        Item { Layout.fillWidth: true }
                        Picker {
                            id: searchMode
                            objectName: "searchMode"
                            Accessible.name: "搜索方式"
                            Layout.preferredWidth: 74
                            Layout.preferredHeight: 28
                            model: library.adultMode ? ["自动", "片名", "番号"] : ["自动", "片名"]
                            currentIndex: 0
                        }
                    }
                    RowLayout {
                        Layout.fillWidth: true
                        spacing: 8
                        TextField {
                            id: searchField
                            objectName: "searchField"
                            Layout.fillWidth: true
                            Layout.preferredHeight: 40
                            Layout.minimumWidth: 120
                            font.family: Theme.family
                            font.pixelSize: 13
                            color: Theme.text
                            selectionColor: Theme.selected
                            selectedTextColor: Theme.text
                            placeholderText: library.adultMode
                                             ? (["搜索片名或番号", "输入电影或剧集名称", "输入番号，如 ABC-123"][searchMode.currentIndex] || "搜索片名或番号")
                                             : (["搜索电影、剧集或动漫", "输入电影或剧集名称"][searchMode.currentIndex] || "搜索电影、剧集或动漫")
                            placeholderTextColor: Theme.subdued
                            selectByMouse: true
                            leftPadding: 38
                            rightPadding: searchField.text.length > 0 ? 32 : 14
                            onAccepted: window.submitSearch()
                            onTextChanged: {
                                if (text.trim().length === 0 && (library.searchState.searched || library.searchState.busy))
                                    library.clearSearch()
                            }
                            background: Rectangle {
                                radius: height / 2; color: Theme.panel
                                border.width: searchField.activeFocus ? 1 : 0
                                border.color: Theme.lineAccent
                                Behavior on border.color { ColorAnimation { duration: Theme.quick } }
                                Glyph {
                                    anchors.left: parent.left; anchors.leftMargin: 14; anchors.verticalCenter: parent.verticalCenter
                                    width: 15; height: 15; name: "search"
                                    ink: searchField.activeFocus ? Theme.accent : Theme.subdued
                                }
                            }
                            MotionButton {
                                visible: searchField.text.length > 0
                                anchors.right: parent.right; anchors.rightMargin: 6; anchors.verticalCenter: parent.verticalCenter
                                touch: 26; appearance: "quiet"; iconName: "close"; hint: "清空搜索与结果"
                                onClicked: { searchField.clear(); library.clearSearch(); searchField.forceActiveFocus() }
                            }
                        }
                        MotionButton { objectName: "searchButton"; touch: 40; text: "搜索"; appearance: "primary"; onClicked: window.submitSearch() }
                    }

                    RowLayout {
                        Layout.fillWidth: true
                        Layout.leftMargin: 4
                        spacing: 6
                        Text {
                            Layout.fillWidth: true
                            text: library.searchState.busy
                                  ? "正在查询 " + library.searchState.done + " / " + library.searchState.total
                                  : library.searchState.searched
                                    ? searchResults.count + " 部结果" + (library.searchState.errors ? "  ·  " + library.searchState.errors + " 个源失败" : "")
                                    : "已启用 " + library.enabledCount + " 个片源"
                            color: Theme.subdued; font.family: Theme.family; font.pixelSize: 12; elide: Text.ElideRight
                        }
                        SpinRing { Layout.preferredHeight: 16; Layout.preferredWidth: 16; stroke: 1.8; running: library.searchState.busy }
                        MotionButton {
                            objectName: "clearSearchButton"
                            visible: library.searchState.busy || library.searchState.searched || searchResults.count > 0
                            touch: 24
                            text: library.searchState.busy ? "停止" : "清空"
                            appearance: "quiet"
                            hint: library.searchState.busy ? "停止搜索并清空列表" : "清空当前搜索结果"
                            onClicked: { searchField.clear(); library.clearSearch() }
                        }
                    }
                    Rectangle {
                        Layout.fillWidth: true; Layout.preferredHeight: 2; radius: 1
                        color: Theme.line
                        opacity: library.searchState.busy ? 1 : 0
                        visible: library.searchState.busy
                        Behavior on opacity { NumberAnimation { duration: Theme.quick } }
                        Rectangle {
                            width: parent.width * (library.searchState.busy && library.searchState.total ? library.searchState.done / library.searchState.total : 0)
                            height: parent.height; radius: 1; color: Theme.accent
                            Behavior on width { NumberAnimation { duration: Theme.reveal; easing.type: Easing.OutCubic } }
                        }
                    }
                    Flickable {
                        id: resultFilterStrip
                        objectName: "resultFilterStrip"
                        Layout.fillWidth: true
                        Layout.preferredHeight: 28
                        visible: library.searchState.searched && (library.resultFilters || []).length > 1
                        clip: true
                        contentWidth: filterChipRow.implicitWidth
                        contentHeight: height
                        flickableDirection: Flickable.HorizontalFlick
                        Row {
                            id: filterChipRow
                            spacing: 6
                            Repeater {
                                model: library.resultFilters || []
                                delegate: Rectangle {
                                    required property string modelData
                                    readonly property bool active: library.resultFilter === modelData
                                    height: 26
                                    width: filterChipLabel.implicitWidth + 18
                                    radius: 13
                                    color: active ? Theme.accentSoft : filterMouse.containsMouse ? Theme.hovered : Theme.panel
                                    border.width: 1
                                    border.color: active ? Theme.lineAccent : Theme.line
                                    Text {
                                        id: filterChipLabel
                                        anchors.centerIn: parent
                                        text: modelData
                                        color: active ? Theme.accent : Theme.muted
                                        font.family: Theme.family; font.pixelSize: 11
                                        font.weight: active ? Font.DemiBold : Font.Normal
                                    }
                                    MouseArea {
                                        id: filterMouse
                                        anchors.fill: parent
                                        hoverEnabled: true
                                        cursorShape: Qt.PointingHandCursor
                                        onClicked: library.setResultFilter(modelData)
                                    }
                                }
                            }
                        }
                    }
                    Item {
                        Layout.fillWidth: true
                        Layout.fillHeight: true

                        ListView {
                            id: searchResults
                            objectName: "searchResults"
                            anchors.fill: parent
                            model: library.results
                            spacing: 5
                            clip: true
                            keyNavigationEnabled: true
                            Keys.onReturnPressed: if (currentItem) window.requestSelectFilm(currentItem.filmKey, currentItem.filmTitle)
                            add: Transition {
                                NumberAnimation { property: "opacity"; from: 0; to: 1; duration: Theme.reveal }
                                NumberAnimation { property: "scale"; from: .97; to: 1; duration: Theme.reveal; easing.type: Easing.OutCubic }
                            }
                            displaced: Transition { NumberAnimation { properties: "y"; duration: 145; easing.type: Easing.OutCubic } }
                            ScrollBar.vertical: SlimScrollBar {}
                            delegate: ItemDelegate {
                                id: resultRow
                                required property string filmKey
                                required property string filmTitle
                                required property string filmYear
                                required property string filmKind
                                required property string filmCode
                                required property int providerCount
                                required property string filmPoster
                                readonly property bool selected: library.selection.key === filmKey
                                width: ListView.view.width - 8
                                implicitHeight: 68
                                leftPadding: 12
                                rightPadding: 10
                                topPadding: 7
                                bottomPadding: 7
                                hoverEnabled: true
                                Accessible.name: filmTitle + "，" + providerCount + " 个片源"
                                HoverHandler { cursorShape: Qt.PointingHandCursor }
                                background: Rectangle {
                                    radius: Theme.radiusSm
                                    color: resultRow.selected ? Theme.selected : resultRow.hovered ? Theme.panel : "transparent"
                                    border.width: resultRow.visualFocus ? 1 : resultRow.selected ? 1 : 0
                                    border.color: resultRow.visualFocus ? Theme.accent : Theme.lineAccent
                                    Behavior on color { ColorAnimation { duration: Theme.quick } }
                                    Rectangle {
                                        anchors.left: parent.left
                                        anchors.verticalCenter: parent.verticalCenter
                                        width: 3
                                        height: resultRow.selected ? 24 : 0
                                        radius: 1.5
                                        color: Theme.accent
                                        Behavior on height { NumberAnimation { duration: Theme.quick; easing.type: Easing.OutCubic } }
                                    }
                                }
                                onClicked: window.requestSelectFilm(filmKey, filmTitle)
                                contentItem: RowLayout {
                                    spacing: 10
                                    Item {
                                        id: rowPosterBox
                                        Layout.preferredWidth: 40
                                        Layout.preferredHeight: 54
                                        Rectangle {
                                            anchors.fill: parent
                                            radius: 7
                                            color: Theme.elevated
                                            Glyph {
                                                anchors.centerIn: parent
                                                width: 16; height: 16
                                                name: "film"
                                                ink: Theme.subdued
                                                opacity: 0.55
                                            }
                                        }
                                        Image {
                                            anchors.fill: parent
                                            visible: resultRow.filmPoster.length > 0
                                            source: resultRow.filmPoster
                                            fillMode: Image.PreserveAspectCrop
                                            asynchronous: true
                                            smooth: true
                                            mipmap: true
                                            opacity: status === Image.Ready ? 1 : 0
                                            Behavior on opacity { NumberAnimation { duration: Theme.reveal } }
                                            layer.enabled: true
                                            layer.smooth: true
                                            layer.effect: MultiEffect {
                                                maskEnabled: true
                                                maskSource: rowPosterMask
                                            }
                                        }
                                        Item {
                                            id: rowPosterMask
                                            anchors.fill: parent
                                            layer.enabled: true
                                            visible: false
                                            Rectangle { anchors.fill: parent; radius: 7; color: "#ffffff"; antialiasing: true }
                                        }
                                        Rectangle {
                                            anchors.fill: parent
                                            radius: 7
                                            color: "transparent"
                                            border.color: Theme.lineStrong
                                        }
                                    }
                                    ColumnLayout {
                                        spacing: 3; Layout.fillWidth: true
                                        Text {
                                            Layout.fillWidth: true; text: resultRow.filmTitle; color: resultRow.selected ? Theme.accent : Theme.text
                                            font.family: Theme.family; font.pixelSize: 13; font.weight: Font.DemiBold; elide: Text.ElideRight
                                            textFormat: Text.PlainText
                                        }
                                        RowLayout {
                                            Layout.fillWidth: true
                                            spacing: 6
                                            Text {
                                                visible: resultRow.filmCode.length > 0
                                                text: resultRow.filmCode
                                                color: Theme.accent
                                                font.family: Theme.monoFamily; font.pixelSize: 11; font.weight: Font.Medium
                                                textFormat: Text.PlainText
                                            }
                                            Text {
                                                Layout.fillWidth: true
                                                text: [resultRow.filmYear, resultRow.filmKind, resultRow.providerCount <= 1 ? "1 个片源" : ""].filter(Boolean).join("  ·  ")
                                                color: Theme.subdued; font.family: Theme.family; font.pixelSize: 11; elide: Text.ElideRight
                                                textFormat: Text.PlainText
                                            }
                                        }
                                    }
                                    Rectangle {
                                        visible: resultRow.providerCount > 1
                                        Layout.preferredHeight: 20
                                        Layout.preferredWidth: multiSourceLabel.implicitWidth + 12
                                        radius: 10
                                        color: Theme.accentSoft
                                        Text {
                                            id: multiSourceLabel
                                            anchors.centerIn: parent
                                            text: resultRow.providerCount + " 源"
                                            color: Theme.accent
                                            font.family: Theme.family; font.pixelSize: 10; font.weight: Font.DemiBold
                                        }
                                    }
                                    Glyph {
                                        name: "arrow"; width: 14; height: 14
                                        ink: resultRow.selected ? Theme.accent : Theme.muted
                                        opacity: resultRow.hovered || resultRow.selected ? 1 : 0
                                        Behavior on opacity { NumberAnimation { duration: Theme.quick } }
                                    }
                                }
                            }
                        }

                        ColumnLayout {
                            id: recentPanel
                            objectName: "recentPanel"
                            anchors.fill: parent
                            spacing: 8
                            visible: searchResults.count === 0 && !library.searchState.searched && !library.searchState.busy
                                     && (library.recentItems.length > 0 || library.favoriteItems.length > 0)

                            RowLayout {
                                Layout.fillWidth: true
                                Layout.leftMargin: 4
                                visible: library.recentItems.length > 0
                                Text { text: "继续观看"; color: Theme.text; font.family: Theme.family; font.pixelSize: 12; font.weight: Font.DemiBold }
                                Item { Layout.fillWidth: true }
                                MotionButton {
                                    touch: 26
                                    text: "清空"
                                    appearance: "quiet"
                                    onClicked: confirmDialog.ask(
                                        "清空观看记录",
                                        "将清除全部 " + library.recentItems.length + " 条播放进度记录，此操作不可撤销。",
                                        "清空记录",
                                        function() { library.clearRecent() }
                                    )
                                }
                            }
                            ListView {
                                Layout.fillWidth: true
                                Layout.fillHeight: true
                                visible: library.recentItems.length > 0
                                model: library.recentItems
                                spacing: 5
                                clip: true
                                ScrollBar.vertical: SlimScrollBar {}
                                delegate: ItemDelegate {
                                    id: recentRow
                                    required property var modelData
                                    width: ListView.view.width - 8
                                    implicitHeight: 56
                                    padding: 9
                                    hoverEnabled: true
                                    HoverHandler { cursorShape: Qt.PointingHandCursor }
                                    onClicked: {
                                        if (["playing", "paused", "loading"].includes(library.media.state)) {
                                            const key = modelData.key
                                            const title = modelData.title || "所选视频"
                                            confirmDialog.ask(
                                                "切换播放",
                                                "当前正在播放「" + (library.media.title || "当前视频") + "」，是否切换到「" + title + "」？",
                                                "确认切换",
                                                function() { library.playRecent(key) },
                                                false
                                            )
                                        } else {
                                            library.playRecent(modelData.key)
                                        }
                                    }
                                    background: Rectangle {
                                        radius: Theme.radiusMd
                                        color: recentRow.hovered ? Theme.panel : "transparent"
                                        Behavior on color { ColorAnimation { duration: Theme.quick } }
                                    }
                                    contentItem: ColumnLayout {
                                        spacing: 5
                                        RowLayout {
                                            Layout.fillWidth: true
                                            spacing: 8
                                            Rectangle {
                                                Layout.preferredWidth: 28; Layout.preferredHeight: 28; radius: 14
                                                color: Theme.accentSoft
                                                Glyph { anchors.centerIn: parent; width: 13; height: 13; name: "play"; ink: Theme.accent }
                                            }
                                            ColumnLayout {
                                                Layout.fillWidth: true
                                                spacing: 1
                                                Text {
                                                    Layout.fillWidth: true
                                                    text: recentRow.modelData.title
                                                    color: Theme.text; font.family: Theme.family; font.pixelSize: 12; font.weight: Font.Medium; elide: Text.ElideRight
                                                }
                                                Text {
                                                    Layout.fillWidth: true
                                                    text: (recentRow.modelData.local ? "本地视频" : "在线点播")
                                                          + (recentRow.modelData.position > 0 ? "  ·  续播 " + window.timeText(recentRow.modelData.position) : "  ·  已看完")
                                                    color: Theme.subdued; font.family: Theme.family; font.pixelSize: 10; elide: Text.ElideRight
                                                }
                                            }
                                            MotionButton {
                                                visible: recentRow.hovered
                                                touch: 24; appearance: "quiet"; iconName: "close"; hint: "移除记录"
                                                onClicked: library.removeRecent(recentRow.modelData.key)
                                            }
                                        }
                                        Rectangle {
                                            Layout.fillWidth: true
                                            Layout.preferredHeight: 2
                                            radius: 1
                                            visible: recentRow.modelData.duration > 0 && recentRow.modelData.position > 0
                                            color: Theme.line
                                            Rectangle {
                                                width: parent.width * Math.min(1, recentRow.modelData.position / Math.max(1, recentRow.modelData.duration))
                                                height: parent.height; radius: 1; color: Theme.accent
                                            }
                                        }
                                    }
                                }
                            }

                            ColumnLayout {
                                Layout.fillWidth: true
                                spacing: 6
                                visible: library.favoriteItems.length > 0
                                RowLayout {
                                    Layout.fillWidth: true
                                    Layout.leftMargin: 4
                                    Text { text: "我的收藏 · 追番"; color: Theme.accent; font.family: Theme.family; font.pixelSize: 12; font.weight: Font.DemiBold }
                                    Item { Layout.fillWidth: true }
                                    MotionButton {
                                        touch: 24; text: "清空"; appearance: "quiet"
                                        onClicked: confirmDialog.ask(
                                            "清空收藏片单",
                                            "将移除全部 " + library.favoriteItems.length + " 部已收藏影片，此操作不可撤销。",
                                            "清空收藏",
                                            function() { library.clearFavorites() }
                                        )
                                    }
                                }
                                ListView {
                                    Layout.fillWidth: true
                                    Layout.preferredHeight: Math.min(library.recentItems.length > 0 ? 186 : 360, contentHeight)
                                    model: library.favoriteItems
                                    spacing: 4
                                    clip: true
                                    ScrollBar.vertical: SlimScrollBar {}
                                    delegate: ItemDelegate {
                                        id: favRow
                                        required property var modelData
                                        width: ListView.view.width - 8
                                        implicitHeight: 46
                                        padding: 8
                                        hoverEnabled: true
                                        HoverHandler { cursorShape: Qt.PointingHandCursor }
                                        onClicked: {
                                            const key = modelData.key
                                            const title = modelData.title || "所选影片"
                                            if (["playing", "paused", "loading"].includes(library.media.state)) {
                                                confirmDialog.ask(
                                                    "切换影片",
                                                    "当前正在播放「" + (library.media.title || "当前视频") + "」，是否停止当前播放并切换到「" + title + "」？",
                                                    "确认切换",
                                                    function() {
                                                        library.stopPlayback()
                                                        library.openFavorite(key)
                                                    },
                                                    false
                                                )
                                            } else {
                                                if (library.media.state !== "idle") library.stopPlayback()
                                                library.openFavorite(key)
                                            }
                                        }
                                        background: Rectangle {
                                            radius: Theme.radiusSm
                                            color: favRow.hovered ? Theme.panel : "transparent"
                                            Behavior on color { ColorAnimation { duration: Theme.quick } }
                                        }
                                        contentItem: RowLayout {
                                            spacing: 8
                                            Rectangle {
                                                Layout.preferredWidth: 26; Layout.preferredHeight: 26; radius: 13
                                                color: Theme.accentSoft
                                                Glyph { anchors.centerIn: parent; width: 13; height: 13; name: "starFill"; ink: Theme.accent }
                                            }
                                            ColumnLayout {
                                                Layout.fillWidth: true
                                                spacing: 1
                                                Text {
                                                    Layout.fillWidth: true
                                                    text: favRow.modelData.title
                                                    color: Theme.text; font.family: Theme.family; font.pixelSize: 12; font.weight: Font.Medium; elide: Text.ElideRight
                                                    textFormat: Text.PlainText
                                                }
                                                Text {
                                                    Layout.fillWidth: true
                                                    text: [favRow.modelData.code, favRow.modelData.note].filter(Boolean).join(" · ")
                                                    color: Theme.subdued; font.family: Theme.family; font.pixelSize: 10; elide: Text.ElideRight
                                                    textFormat: Text.PlainText
                                                }
                                            }
                                            MotionButton {
                                                visible: favRow.hovered
                                                touch: 22; appearance: "quiet"; iconName: "close"; hint: "取消收藏"
                                                onClicked: library.removeFavorite(favRow.modelData.key)
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        ColumnLayout {
                            anchors.left: parent.left
                            anchors.right: parent.right
                            anchors.verticalCenter: parent.verticalCenter
                            anchors.verticalCenterOffset: -24
                            spacing: 10
                            opacity: searchResults.count === 0 && !recentPanel.visible ? 1 : 0
                            visible: opacity > 0
                            Behavior on opacity { NumberAnimation { duration: Theme.reveal } }
                            Rectangle {
                                Layout.alignment: Qt.AlignHCenter
                                Layout.preferredWidth: 56; Layout.preferredHeight: 56; radius: 28
                                color: Theme.accentSoft
                                Glyph { anchors.centerIn: parent; width: 22; height: 22; name: library.searchState.busy ? "layers" : "film"; ink: Theme.accent }
                            }
                            Text {
                                Layout.fillWidth: true
                                horizontalAlignment: Text.AlignHCenter
                                text: library.searchState.busy ? "正在找片"
                                      : library.searchState.errors > 0 && library.searchState.errors === library.searchState.total ? "所有片源查询失败"
                                      : library.searchState.searched ? "未找到匹配影片"
                                      : (library.adultMode ? "按片名或番号查找" : "搜索电影、剧集或动漫")
                                color: Theme.text; font.family: Theme.family; font.pixelSize: 15; font.weight: Font.DemiBold
                            }
                            Text {
                                Layout.fillWidth: true
                                horizontalAlignment: Text.AlignHCenter
                                text: library.searchState.busy ? "各片源返回的结果会陆续出现。"
                                      : library.searchState.errors > 0 && library.searchState.errors === library.searchState.total ? "检查网络或代理，然后重试。可在片源管理中查看失败原因。"
                                      : library.searchState.code ? "当前片源未返回 " + library.searchState.code + " 的匹配结果。"
                                      : library.searchState.searched ? "试试简短片名或常用译名。"
                                      : library.enabledCount ? (library.adultMode ? "例如 ABC-123，也可以输入 ABC123。\n按 Ctrl+K 可快速聚焦搜索框。" : "输入影片、剧集或动漫关键词跨源检索。\n按 Ctrl+K 可快速聚焦搜索框。")
                                      : "导入或启用片源后即可跨源检索。"
                                color: Theme.subdued; font.family: Theme.family; font.pixelSize: 12; lineHeight: 1.45; wrapMode: Text.Wrap
                            }
                            MotionButton {
                                Layout.alignment: Qt.AlignHCenter
                                Layout.topMargin: 4
                                visible: !library.searchState.busy && !library.enabledCount
                                touch: 34
                                text: "管理片源"
                                iconName: "layers"
                                onClicked: sourceSheet.open()
                            }
                        }
                    }
                }
            }

            ColumnLayout {
                Layout.fillHeight: true
                Layout.fillWidth: true
                spacing: window.compactPlayer ? 0 : 12

                Item {
                    id: stage
                    objectName: "playerStage"
                    Layout.fillWidth: true
                    Layout.fillHeight: true
                    readonly property bool playbackVisible: library.frameUrl.length > 0
                    readonly property bool working: library.media.state === "loading" || (!playbackVisible && library.media.state === "playing")
                    readonly property bool hasContent: library.media.state !== "idle" || library.selection.key.length > 0

                    Rectangle {
                        anchors.fill: parent
                        color: Theme.dark
                        radius: window.compactPlayer ? 0 : Theme.radiusLg
                    }

                    Item {
                        id: stageMedia
                        anchors.fill: parent
                        layer.enabled: !window.compactPlayer
                        layer.smooth: true
                        layer.effect: MultiEffect {
                            maskEnabled: true
                            maskSource: stageMask
                        }

                        Image {
                            anchors.fill: parent
                            fillMode: Image.PreserveAspectCrop
                            source: library.coverUrl
                            opacity: stage.playbackVisible ? 0 : 1
                            visible: opacity > 0
                            Behavior on opacity { NumberAnimation { duration: 295; easing.type: Easing.OutCubic } }
                        }
                        Image {
                            id: ambientBackdrop
                            anchors.fill: parent
                            fillMode: Image.PreserveAspectCrop
                            asynchronous: true
                            smooth: true
                            source: (!stage.playbackVisible && (library.selection.poster || "").length > 0) ? library.selection.poster : ""
                            opacity: (!stage.playbackVisible && source.toString().length > 0 && status === Image.Ready) ? 0.24 : 0
                            visible: opacity > 0
                            Behavior on opacity { NumberAnimation { duration: 320; easing.type: Easing.OutCubic } }
                        }
                        Rectangle {
                            anchors.fill: parent
                            opacity: stage.playbackVisible ? 0 : 1
                            visible: opacity > 0
                            gradient: Gradient {
                                orientation: Gradient.Horizontal
                                GradientStop { position: 0.0; color: "#e60b0d12" }
                                GradientStop { position: .48; color: "#680b0d12" }
                                GradientStop { position: 1.0; color: "#140b0d12" }
                            }
                            Behavior on opacity { NumberAnimation { duration: 295 } }
                        }
                        Item {
                            id: aspectViewport
                            readonly property real targetRatio: window.aspectMode === 3 ? (16.0 / 9.0)
                                                                : window.aspectMode === 4 ? (4.0 / 3.0) : 0
                            width: targetRatio > 0 ? Math.min(parent.width, parent.height * targetRatio) : parent.width
                            height: targetRatio > 0 ? Math.min(parent.height, parent.width / targetRatio) : parent.height
                            anchors.centerIn: parent
                            clip: true
                            Image {
                                objectName: "videoFrame"
                                anchors.fill: parent
                                source: library.frameUrl
                                cache: false
                                retainWhileLoading: true
                                fillMode: window.aspectMode === 1 ? Image.PreserveAspectCrop
                                          : (window.aspectMode === 2 || window.aspectMode === 3 || window.aspectMode === 4) ? Image.Stretch
                                          : Image.PreserveAspectFit
                                opacity: stage.playbackVisible ? 1 : 0
                                visible: opacity > 0
                                Behavior on opacity { NumberAnimation { duration: 250 } }
                            }
                        }
                        Rectangle {
                            anchors.left: parent.left
                            anchors.right: parent.right
                            anchors.bottom: parent.bottom
                            height: 150
                            opacity: controls.opacity
                            visible: opacity > 0
                            gradient: Gradient {
                                GradientStop { position: 0.0; color: "#00080a0e" }
                                GradientStop { position: 1.0; color: "#c4080a0e" }
                            }
                        }
                    }

                    Item {
                        id: stageMask
                        anchors.fill: parent
                        layer.enabled: true
                        visible: false
                        Rectangle {
                            anchors.fill: parent
                            radius: Theme.radiusLg
                            color: "#ffffff"
                            antialiasing: true
                        }
                    }

                    Rectangle {
                        objectName: "captionBand"
                        anchors.horizontalCenter: parent.horizontalCenter
                        anchors.bottom: parent.bottom
                        anchors.bottomMargin: 18 + controls.opacity * (controls.height + (window.theater ? 20 : 12))
                        width: Math.min(parent.width - 36, 760, caption.implicitWidth + 32)
                        height: caption.height + 14
                        radius: Theme.radiusSm
                        color: "#bf090b0f"
                        border.color: "#12ffffff"
                        visible: stage.playbackVisible && caption.text.length > 0
                        Text {
                            id: caption
                            objectName: "captionText"
                            width: parent.width - 32
                            anchors.centerIn: parent
                            text: library.subtitles.text
                            textFormat: Text.PlainText
                            color: Theme.text
                            style: Text.Outline
                            styleColor: "#78000000"
                            horizontalAlignment: Text.AlignHCenter
                            wrapMode: Text.Wrap
                            font.family: Theme.family
                            font.pixelSize: Math.round((window.theater ? 27 : window.miniMode ? 14 : 20) * (library.subtitles.fontScale || 1.0))
                            font.weight: Font.Medium
                        }
                    }

                    Rectangle {
                        anchors.top: parent.top; anchors.left: parent.left; anchors.margins: window.theater ? 18 : 14
                        width: Math.min(parent.width - 150, statusPillRow.implicitWidth + 24)
                        height: 32; radius: 16
                        visible: library.subtitles.active && library.subtitles.busy && !library.subtitles.covered
                        color: Theme.glass; border.color: Theme.line
                        RowLayout {
                            id: statusPillRow
                            anchors.fill: parent
                            anchors.leftMargin: 10
                            anchors.rightMargin: 12
                            spacing: 8
                            SpinRing { Layout.preferredWidth: 14; Layout.preferredHeight: 14; stroke: 2.0; running: parent.visible }
                            Text {
                                id: captionStatus
                                Layout.fillWidth: true
                                text: library.subtitles.status
                                color: Theme.text; font.family: Theme.family; font.pixelSize: 12; elide: Text.ElideRight
                                textFormat: Text.PlainText
                            }
                        }
                    }

                    Timer {
                        id: singleClickTimer
                        interval: 210
                        onTriggered: {
                            if (["playing", "paused", "ended"].includes(library.media.state)) {
                                const nextPaused = library.media.state === "playing"
                                library.togglePause()
                                window.showHud(nextPaused ? "pause" : "play", nextPaused ? "已暂停" : "继续播放")
                            }
                        }
                    }
                    MouseArea {
                        property point downAt: Qt.point(0, 0)
                        property bool draggedMini: false
                        anchors.fill: parent
                        acceptedButtons: Qt.LeftButton
                        enabled: window.miniMode || ["playing", "paused", "ended"].includes(library.media.state)
                        onPressed: mouse => {
                            downAt = Qt.point(mouse.x, mouse.y)
                            draggedMini = false
                        }
                        onPositionChanged: mouse => {
                            if (window.miniMode && pressed && !draggedMini
                                    && Math.abs(mouse.x - downAt.x) + Math.abs(mouse.y - downAt.y) > 5) {
                                draggedMini = true
                                singleClickTimer.stop()
                                library.moveWindow()
                            }
                        }
                        onClicked: {
                            if (!draggedMini && ["playing", "paused", "ended"].includes(library.media.state))
                                singleClickTimer.restart()
                        }
                        onDoubleClicked: {
                            singleClickTimer.stop()
                            if (window.miniMode) window.toggleMiniMode()
                            else window.toggleTheater()
                        }
                        onWheel: wheel => {
                            const delta = wheel.angleDelta.y > 0 ? 5 : -5
                            const nextVol = Math.max(0, Math.min(200, library.volume + delta))
                            library.setVolume(nextVol)
                            window.showHud(nextVol > 0 ? "volume" : "mute", (nextVol > 100 ? "增益 " : "音量 ") + nextVol + "%", nextVol / 200.0)
                        }
                    }
                    HoverHandler {
                        id: stageHover
                        onHoveredChanged: {
                            if (hovered) window.wakeHud()
                            else window.syncHudForMedia()
                        }
                        onPointChanged: if (hovered) window.observePointer(point.position)
                    }

                    // Center Frosted-Glass Play button when paused (IINA / Apple TV desktop style).
                    Rectangle {
                        id: centerPlayOverlay
                        objectName: "centerPlayOverlay"
                        anchors.centerIn: parent
                        width: window.miniMode ? 48 : 68
                        height: width
                        radius: width / 2
                        color: centerPlayMouse.containsMouse ? "#cc151922" : "#a610131a"
                        border.width: 1
                        border.color: centerPlayMouse.containsMouse ? Theme.lineAccent : Theme.lineStrong
                        opacity: library.media.state === "paused" && !window.episodeDrawerOpen && !stage.working && !library.media.buffering && !library.media.seeking && window.hudBadgeText.length === 0 ? 1 : 0
                        scale: centerPlayMouse.containsMouse ? 1.06 : (opacity > 0 ? 1 : 0.9)
                        visible: opacity > 0
                        z: 3
                        Behavior on opacity { NumberAnimation { duration: Theme.quick } }
                        Behavior on scale { NumberAnimation { duration: Theme.quick; easing.type: Easing.OutCubic } }
                        Behavior on color { ColorAnimation { duration: Theme.quick } }
                        Glyph {
                            anchors.centerIn: parent
                            anchors.horizontalCenterOffset: 2
                            width: window.miniMode ? 20 : 28
                            height: width
                            name: "play"
                            ink: Theme.accent
                        }
                        MouseArea {
                            id: centerPlayMouse
                            anchors.fill: parent
                            hoverEnabled: true
                            cursorShape: Qt.PointingHandCursor
                            onClicked: {
                                library.togglePause()
                                window.showHud("play", "继续播放")
                            }
                        }
                    }

                    Rectangle {
                        id: centerHud
                        objectName: "centerHud"
                        anchors.centerIn: parent
                        width: hudRow.implicitWidth + 32
                        height: 44
                        radius: 22
                        color: "#e010131a"
                        border.color: Theme.lineStrong
                        opacity: window.hudBadgeText.length > 0 ? 1 : 0
                        scale: window.hudBadgeText.length > 0 ? 1 : 0.92
                        visible: opacity > 0
                        z: 3
                        Behavior on opacity { NumberAnimation { duration: Theme.quick } }
                        Behavior on scale { NumberAnimation { duration: Theme.quick; easing.type: Easing.OutCubic } }
                        RowLayout {
                            id: hudRow
                            anchors.centerIn: parent
                            spacing: 9
                            Glyph {
                                visible: window.hudBadgeIcon.length > 0
                                width: 16; height: 16
                                name: window.hudBadgeIcon
                                ink: Theme.accent
                            }
                            Rectangle {
                                visible: window.hudBadgeRatio >= 0
                                Layout.preferredWidth: 96
                                Layout.preferredHeight: 4
                                radius: 2
                                color: "#36ffffff"
                                Rectangle {
                                    width: parent.width * Math.max(0, Math.min(1, window.hudBadgeRatio))
                                    height: parent.height
                                    radius: 2
                                    color: Theme.accent
                                }
                            }
                            Text {
                                text: window.hudBadgeText
                                color: Theme.text
                                font.family: window.hudBadgeRatio >= 0 ? Theme.monoFamily : Theme.family
                                font.pixelSize: 13
                                font.weight: Font.DemiBold
                            }
                        }
                    }

                    Rectangle {
                        id: bufferingPill
                        objectName: "bufferingPill"
                        anchors.centerIn: parent
                        anchors.verticalCenterOffset: window.hudBadgeText.length > 0 ? 54 : 0
                        width: bufRow.implicitWidth + 28
                        height: 38
                        radius: 19
                        color: "#d9090a0e"
                        border.color: Theme.lineStrong
                        visible: library.media.switching || (["playing", "paused"].includes(library.media.state)
                                 && (!!library.media.buffering || !!library.media.seeking) && !stage.working)
                        z: 3
                        Behavior on anchors.verticalCenterOffset { NumberAnimation { duration: Theme.quick; easing.type: Easing.OutCubic } }
                        RowLayout {
                            id: bufRow
                            anchors.centerIn: parent
                            spacing: 8
                            SpinRing { Layout.preferredWidth: 16; Layout.preferredHeight: 16; stroke: 2.0; running: bufferingPill.visible }
                            Text {
                                text: library.media.switching ? "正在切换线路…" : library.media.bufferingText
                                      + (window.miniMode ? "" : "  " + library.metrics.speed + " · " + library.metrics.buffer + "s"
                                         + (library.metrics.retries ? " · 重连 " + library.metrics.retries + " 次" : ""))
                                Layout.maximumWidth: Math.max(100, stage.width - 200)
                                elide: Text.ElideRight
                                color: Theme.text
                                font.family: Theme.family
                                font.pixelSize: 12
                                font.weight: Font.Medium
                            }
                            MotionButton {
                                touch: 26; appearance: "quiet"
                                text: library.media.switching ? "取消" : "停止"
                                onClicked: library.media.switching ? library.cancelSwitch() : library.stopPlayback()
                            }
                        }
                    }

                    Row {
                        anchors.left: parent.left; anchors.top: parent.top; anchors.margins: 14
                        spacing: 6; z: 4
                        visible: opacity > 0
                        opacity: (!window.miniMode && library.media.state !== "idle" && !window.episodeDrawerOpen
                                  && (window.hudAwake || library.media.state !== "playing" || library.media.buffering)) ? 1 : 0
                        Behavior on opacity { NumberAnimation { duration: Theme.quick } }
                        MotionButton {
                            objectName: "metricsButton"
                            touch: 32; text: "播放信息"; hint: "解码、缓冲与跳过设置 (Ctrl+I)"
                            onClicked: playbackPanel.open()
                        }
                        MotionButton {
                            objectName: "bestSourceButton"
                            touch: 32; text: "一键换源"; visible: !!library.media.canSwitch
                            enabled: !library.media.switching && !library.media.recovering
                            hint: "优先尝试同集起播最快的其他片源"
                            onClicked: library.bestSource()
                        }
                    }

                    ColumnLayout {
                        id: hero
                        x: Math.max(30, stage.width * .068)
                        y: Math.max(20, (stage.height - height) * .48)
                        width: Math.max(220, Math.min(440, stage.width * .68))
                        spacing: 12
                        opacity: library.media.state === "idle" && library.selection.key.length === 0 ? 1 : 0
                        visible: opacity > 0
                        enabled: library.media.state === "idle" && library.selection.key.length === 0
                        transform: Translate { y: (1 - hero.opacity) * 8 }
                        Behavior on opacity { NumberAnimation { duration: Theme.reveal } }
                        Text {
                            Layout.fillWidth: true
                            text: "播放影片"
                            color: Theme.text; font.family: Theme.family
                            font.pixelSize: stage.width < 670 ? 32 : 38; font.weight: Font.DemiBold
                        }
                        Text {
                            Layout.fillWidth: true
                            text: library.adultMode
                                  ? "在左侧搜索片名或番号，或直接打开本地视频与播放链接。"
                                  : "在左侧搜索电影、剧集或动漫，或直接打开本地视频与播放链接。"
                            color: "#cfd3de"; font.family: Theme.family; font.pixelSize: 14; lineHeight: 1.45; wrapMode: Text.Wrap
                        }
                        RowLayout {
                            Layout.topMargin: 8
                            spacing: 10
                            MotionButton {
                                text: "打开本地视频"
                                iconName: "folder"
                                appearance: "primary"
                                onClicked: fileDialog.open()
                            }
                            MotionButton {
                                text: "播放链接"
                                iconName: "link"
                                onClicked: linkDialog.open()
                            }
                        }
                    }

                    Rectangle {
                        id: filmPreviewCard
                        objectName: "filmPreviewCard"
                        readonly property bool active: library.media.state === "idle" && library.selection.key.length > 0
                        property bool batchDownloadMode: false
                        property bool descExpanded: false
                        property bool reverseEpisodes: false
                        property var batchSelected: ({})
                        readonly property string selectionContextKey: library.selection.key + "|" + library.selection.providerId + "|" + library.selection.lineIndex
                        readonly property string selectedEpisodeName: (library.selection.episodeIndex >= 0 && library.selection.episodeIndex < library.selection.episodes.length)
                                                                      ? library.selection.episodes[library.selection.episodeIndex] : ""
                        readonly property int batchCount: Object.keys(batchSelected).length
                        onSelectionContextKeyChanged: {
                            batchDownloadMode = false
                            descExpanded = false
                            reverseEpisodes = false
                            batchSelected = ({})
                        }
                        function toggleBatchIndex(idx) {
                            const next = Object.assign({}, batchSelected)
                            if (next[idx]) delete next[idx]
                            else next[idx] = true
                            batchSelected = next
                        }
                        function selectAllBatch() {
                            const next = {}
                            for (let i = 0; i < library.selection.episodes.length; ++i) next[i] = true
                            batchSelected = next
                        }
                        function batchIndices() {
                            return Object.keys(batchSelected).map(function(k) { return Number(k) }).sort(function(a, b) { return a - b })
                        }
                        anchors.verticalCenter: parent.verticalCenter
                        anchors.left: parent.left
                        anchors.leftMargin: Math.max(24, Math.min(48, (stage.width - width) / 2))
                        width: Math.min(680, stage.width - 48)
                        height: Math.min(stage.height - 80, previewCol.implicitHeight + 48)
                        radius: Theme.radiusLg
                        color: "#d912151c"
                        border.color: Theme.lineStrong
                        opacity: active ? 1 : 0
                        visible: opacity > 0
                        enabled: active
                        transform: Translate { y: (1 - filmPreviewCard.opacity) * 10 }
                        Behavior on opacity { NumberAnimation { duration: Theme.reveal } }

                        ColumnLayout {
                            id: previewCol
                            anchors.fill: parent
                            anchors.margins: 24
                            spacing: 14

                            RowLayout {
                                Layout.fillWidth: true
                                spacing: 18

                                Item {
                                    id: detailPosterBox
                                    objectName: "detailPosterBox"
                                    visible: (library.selection.poster || "").length > 0
                                    Layout.preferredWidth: 104
                                    Layout.preferredHeight: 144
                                    Layout.alignment: Qt.AlignTop
                                    Image {
                                        anchors.fill: parent
                                        source: library.selection.poster || ""
                                        fillMode: Image.PreserveAspectCrop
                                        asynchronous: true
                                        smooth: true
                                        mipmap: true
                                        opacity: status === Image.Ready ? 1 : 0
                                        Behavior on opacity { NumberAnimation { duration: Theme.reveal } }
                                        layer.enabled: true
                                        layer.smooth: true
                                        layer.effect: MultiEffect {
                                            maskEnabled: true
                                            maskSource: detailPosterMask
                                        }
                                    }
                                    Item {
                                        id: detailPosterMask
                                        anchors.fill: parent
                                        layer.enabled: true
                                        visible: false
                                        Rectangle { anchors.fill: parent; radius: Theme.radiusSm; color: "#ffffff"; antialiasing: true }
                                    }
                                    Rectangle {
                                        anchors.fill: parent
                                        radius: Theme.radiusSm
                                        color: "transparent"
                                        border.color: Theme.lineStrong
                                    }
                                }

                                ColumnLayout {
                                    Layout.fillWidth: true
                                    Layout.alignment: Qt.AlignTop
                                    spacing: 8
                                    RowLayout {
                                        Layout.fillWidth: true
                                        spacing: 8
                                        Text {
                                            Layout.fillWidth: true
                                            text: library.selection.title
                                            color: Theme.text
                                            font.family: Theme.family; font.pixelSize: 22; font.weight: Font.DemiBold
                                            wrapMode: Text.Wrap; maximumLineCount: 2; elide: Text.ElideRight
                                            textFormat: Text.PlainText
                                        }
                                        MotionButton {
                                            objectName: "favoriteFilmButton"
                                            touch: 34
                                            iconName: library.selection.isFavorite ? "starFill" : "star"
                                            text: library.selection.isFavorite ? "已收藏" : "收藏"
                                            appearance: library.selection.isFavorite ? "primary" : "quiet"
                                            hint: library.selection.isFavorite ? "从追番/收藏列表中移除" : "加入我的收藏"
                                            onClicked: library.toggleFavorite()
                                        }
                                    }
                                    Flow {
                                        Layout.fillWidth: true
                                        spacing: 6
                                        Rectangle {
                                            visible: (library.selection.code || "").length > 0
                                            height: 22; width: codeChip.implicitWidth + 14; radius: 11
                                            color: Theme.accentSoft; border.color: Theme.lineAccent
                                            Text {
                                                id: codeChip; anchors.centerIn: parent
                                                text: library.selection.code || ""
                                                color: Theme.accent; font.family: Theme.monoFamily; font.pixelSize: 11; font.weight: Font.DemiBold
                                            }
                                        }
                                        Repeater {
                                            model: [library.selection.year, library.selection.category, library.selection.note].filter(Boolean)
                                            delegate: Rectangle {
                                                required property string modelData
                                                height: 22; width: metaChip.implicitWidth + 14; radius: 11
                                                color: Theme.elevated
                                                Text {
                                                    id: metaChip; anchors.centerIn: parent
                                                    text: modelData; color: Theme.muted; font.family: Theme.family; font.pixelSize: 11
                                                    textFormat: Text.PlainText
                                                }
                                            }
                                        }
                                    }
                                    ColumnLayout {
                                        Layout.fillWidth: true
                                        visible: (library.selection.description || "").length > 0
                                        spacing: 3
                                        Text {
                                            Layout.fillWidth: true
                                            text: library.selection.description || ""
                                            color: Theme.muted
                                            font.family: Theme.family; font.pixelSize: 12; lineHeight: 1.5
                                            wrapMode: Text.Wrap
                                            maximumLineCount: filmPreviewCard.descExpanded ? 12 : 3
                                            elide: Text.ElideRight
                                            textFormat: Text.PlainText
                                        }
                                        Text {
                                            visible: (library.selection.description || "").length > 88
                                            text: filmPreviewCard.descExpanded ? "收起简介" : "展开全部"
                                            color: Theme.accent
                                            font.family: Theme.family; font.pixelSize: 11; font.weight: Font.Medium
                                            MouseArea {
                                                anchors.fill: parent
                                                cursorShape: Qt.PointingHandCursor
                                                onClicked: filmPreviewCard.descExpanded = !filmPreviewCard.descExpanded
                                            }
                                        }
                                    }
                                }
                            }

                            RowLayout {
                                Layout.fillWidth: true
                                spacing: 8
                                Picker {
                                    Layout.fillWidth: true; Layout.minimumWidth: 110
                                    Accessible.name: "片源"; placeholder: "片源"
                                    model: library.selection.providers; currentIndex: library.selection.sourceIndex
                                    onActivated: index => library.selectSource(library.selection.providerIds[index])
                                }
                                Picker {
                                    Layout.fillWidth: true; Layout.minimumWidth: 110
                                    Accessible.name: "线路"; placeholder: "线路"
                                    enabled: count > 0; model: library.selection.lines; currentIndex: library.selection.lineIndex
                                    onActivated: index => library.selectLine(index)
                                }
                            }

                            RowLayout {
                                Layout.fillWidth: true
                                visible: library.selection.pending || (library.selection.status || "").length > 0
                                spacing: 8
                                SpinRing { Layout.preferredWidth: 16; Layout.preferredHeight: 16; stroke: 1.8; running: library.selection.pending }
                                Text {
                                    Layout.fillWidth: true
                                    text: library.selection.pending ? "正在解析播放线路…" : (library.selection.status || "")
                                    color: library.selection.status ? Theme.danger : Theme.muted
                                    font.family: Theme.family; font.pixelSize: 12; wrapMode: Text.Wrap
                                }
                            }

                            RowLayout {
                                Layout.fillWidth: true
                                visible: !library.selection.pending && library.selection.episodes.length > 1
                                spacing: 6
                                Text {
                                    Layout.fillWidth: true
                                    text: filmPreviewCard.batchDownloadMode
                                          ? "勾选要下载的剧集（已选 " + filmPreviewCard.batchCount + " / " + library.selection.episodes.length + " 集）"
                                          : "剧集（单击选中，双击立即播放）"
                                    color: filmPreviewCard.batchDownloadMode ? Theme.accent : Theme.subdued
                                    font.family: Theme.family; font.pixelSize: 11
                                }
                                MotionButton {
                                    touch: 24; appearance: "quiet"
                                    text: filmPreviewCard.reverseEpisodes ? "倒序" : "正序"
                                    activeDot: filmPreviewCard.reverseEpisodes
                                    hint: "切换剧集正序 / 倒序排列"
                                    onClicked: filmPreviewCard.reverseEpisodes = !filmPreviewCard.reverseEpisodes
                                }
                                MotionButton {
                                    visible: filmPreviewCard.batchDownloadMode
                                    touch: 24; appearance: "quiet"
                                    text: filmPreviewCard.batchCount === library.selection.episodes.length ? "清空" : "全选"
                                    onClicked: {
                                        if (filmPreviewCard.batchCount === library.selection.episodes.length) filmPreviewCard.batchSelected = ({})
                                        else filmPreviewCard.selectAllBatch()
                                    }
                                }
                            }

                            Flickable {
                                id: episodeGridFlick
                                objectName: "episodeGrid"
                                Layout.fillWidth: true
                                Layout.fillHeight: true
                                Layout.maximumHeight: 184
                                Layout.preferredHeight: Math.min(184, episodeFlow.implicitHeight)
                                visible: !library.selection.pending && library.selection.episodes.length > 0
                                clip: true
                                contentWidth: width
                                contentHeight: episodeFlow.implicitHeight
                                ScrollBar.vertical: SlimScrollBar {}

                                Flow {
                                    id: episodeFlow
                                    width: episodeGridFlick.width - 10
                                    spacing: 6
                                    Repeater {
                                        model: library.selection.episodes.length
                                        delegate: Rectangle {
                                            id: epChip
                                            required property int index
                                            readonly property int epIdx: filmPreviewCard.reverseEpisodes
                                                                         ? (library.selection.episodes.length - 1 - index)
                                                                         : index
                                            readonly property string epName: library.selection.episodes[epIdx] || ""
                                            readonly property bool batchChecked: filmPreviewCard.batchDownloadMode && !!filmPreviewCard.batchSelected[epIdx]
                                            readonly property bool selected: filmPreviewCard.batchDownloadMode ? batchChecked : (library.selection.episodeIndex === epIdx)
                                            width: Math.min(episodeFlow.width, Math.max(68, epChipText.implicitWidth + 24))
                                            height: 32
                                            radius: Theme.radiusSm
                                            color: selected ? Theme.accentSoft : epMouse.containsMouse ? Theme.hovered : Theme.elevated
                                            border.width: selected ? 1 : 0
                                            border.color: Theme.lineAccent
                                            Behavior on color { ColorAnimation { duration: Theme.quick } }
                                            Text {
                                                id: epChipText
                                                anchors.centerIn: parent
                                                width: Math.min(implicitWidth, parent.width - 14)
                                                text: (epChip.batchChecked ? "✓ " : "") + epChip.epName
                                                color: epChip.selected ? Theme.accent : Theme.text
                                                font.family: Theme.family; font.pixelSize: 12
                                                font.weight: epChip.selected ? Font.DemiBold : Font.Normal
                                                elide: Text.ElideRight; horizontalAlignment: Text.AlignHCenter
                                                textFormat: Text.PlainText
                                            }
                                            MouseArea {
                                                id: epMouse
                                                anchors.fill: parent
                                                hoverEnabled: true
                                                cursorShape: Qt.PointingHandCursor
                                                onClicked: {
                                                    if (filmPreviewCard.batchDownloadMode) filmPreviewCard.toggleBatchIndex(epChip.epIdx)
                                                    else library.selectEpisode(epChip.epIdx)
                                                }
                                                onDoubleClicked: {
                                                    if (!filmPreviewCard.batchDownloadMode) library.playEpisode(epChip.epIdx)
                                                }
                                            }
                                        }
                                    }
                                }
                            }

                            RowLayout {
                                Layout.fillWidth: true
                                Layout.topMargin: 2
                                spacing: 8
                                MotionButton {
                                    visible: !filmPreviewCard.batchDownloadMode
                                    touch: 38
                                    text: library.selection.episodes.length > 1 && filmPreviewCard.selectedEpisodeName
                                          ? "播放 " + filmPreviewCard.selectedEpisodeName : "播放正片"
                                    iconName: "play"; appearance: "primary"
                                    enabled: library.selection.episodeIndex >= 0
                                    onClicked: library.playSelection()
                                }
                                MotionButton {
                                    visible: !filmPreviewCard.batchDownloadMode
                                    touch: 38
                                    text: library.selection.episodes.length > 1 && filmPreviewCard.selectedEpisodeName
                                          ? "下载 " + filmPreviewCard.selectedEpisodeName : "下载"
                                    iconName: "download"
                                    hint: "下载当前选中剧集为本地 MP4"
                                    enabled: library.selection.episodeIndex >= 0
                                    onClicked: library.downloadSelection()
                                }
                                MotionButton {
                                    objectName: "batchDownloadToggleButton"
                                    visible: !filmPreviewCard.batchDownloadMode && library.selection.episodes.length > 1 && !library.selection.pending
                                    touch: 38
                                    text: "多选下载"
                                    appearance: "quiet"
                                    hint: "批量勾选多集一起加入下载队列"
                                    onClicked: {
                                        filmPreviewCard.batchDownloadMode = true
                                        const initial = {}
                                        if (library.selection.episodeIndex >= 0) initial[library.selection.episodeIndex] = true
                                        filmPreviewCard.batchSelected = initial
                                    }
                                }
                                MotionButton {
                                    objectName: "confirmBatchDownloadButton"
                                    visible: filmPreviewCard.batchDownloadMode
                                    touch: 38
                                    text: "下载已选 (" + filmPreviewCard.batchCount + " 集)"
                                    iconName: "download"; appearance: "primary"
                                    enabled: filmPreviewCard.batchCount > 0
                                    onClicked: {
                                        library.downloadEpisodes(filmPreviewCard.batchIndices())
                                        filmPreviewCard.batchDownloadMode = false
                                        filmPreviewCard.batchSelected = ({})
                                    }
                                }
                                MotionButton {
                                    visible: filmPreviewCard.batchDownloadMode
                                    touch: 38
                                    text: "取消"
                                    appearance: "quiet"
                                    onClicked: {
                                        filmPreviewCard.batchDownloadMode = false
                                        filmPreviewCard.batchSelected = ({})
                                    }
                                }
                                MotionButton {
                                    visible: !filmPreviewCard.batchDownloadMode && !!library.selection.canCast && !library.selection.pending
                                    touch: 38
                                    text: "投屏"; iconName: "cast"; appearance: "quiet"
                                    hint: "DLNA 投屏到电视或复制视频流直链"
                                    onClicked: dlnaDialog.open()
                                }
                                MotionButton {
                                    visible: !filmPreviewCard.batchDownloadMode && !!library.selection.pageUrl && !library.selection.pending
                                    touch: 38
                                    text: "来源网页"; iconName: "link"; appearance: "quiet"
                                    hint: "在默认浏览器中打开原站点页面"
                                    onClicked: library.openSourcePage()
                                }
                                Item { Layout.fillWidth: true }
                            }
                        }
                    }

                    ColumnLayout {
                        anchors.centerIn: parent
                        width: Math.min(380, stage.width - 48)
                        spacing: 12
                        visible: opacity > 0
                        opacity: stage.working || library.media.state === "error" ? 1 : 0
                        Behavior on opacity { NumberAnimation { duration: Theme.reveal } }
                        SpinRing { Layout.alignment: Qt.AlignHCenter; Layout.preferredWidth: 32; Layout.preferredHeight: 32; stroke: 2.4; running: stage.working }
                        Text {
                            Layout.fillWidth: true
                            text: stage.working ? (library.media.recovering ? "正在恢复播放" : "正在打开视频…") : "暂时无法播放"
                            horizontalAlignment: Text.AlignHCenter; color: Theme.text; font.family: Theme.family; font.pixelSize: 20; font.weight: Font.DemiBold
                        }
                        Text {
                            Layout.fillWidth: true
                            text: library.media.message || library.media.title
                            horizontalAlignment: Text.AlignHCenter; color: Theme.muted; font.family: Theme.family; font.pixelSize: 13; wrapMode: Text.Wrap
                        }
                        RowLayout {
                            Layout.alignment: Qt.AlignHCenter
                            spacing: 8
                            visible: library.media.state === "error"
                            MotionButton { text: "重试"; iconName: "replay"; appearance: "primary"; onClicked: library.retry() }
                            MotionButton { text: "换源"; visible: !!library.media.canSwitch; onClicked: library.bestSource() }
                            MotionButton { text: "返回"; onClicked: library.stopPlayback() }
                        }
                        MotionButton {
                            Layout.alignment: Qt.AlignHCenter
                            visible: stage.working && !library.media.switching
                            text: "取消加载"
                            onClicked: library.stopPlayback()
                        }
                    }

                    Rectangle {
                        id: skipIntroPill
                        objectName: "skipIntroPill"
                        readonly property bool shouldShow: ["playing", "paused"].includes(library.media.state)
                                                           && !window.miniMode && !window.skipIntroDismissed
                                                           && library.media.duration >= 600
                                                           && library.position >= 3 && library.position < (library.media.intro || 85)
                        anchors.left: parent.left
                        anchors.bottom: parent.bottom
                        anchors.leftMargin: window.theater ? 22 : 16
                        anchors.bottomMargin: (controls.visible ? controls.height + (window.theater ? 30 : 22) : 20)
                        height: 34
                        width: skipIntroRow.implicitWidth + 20
                        radius: 17
                        color: "#d9161922"
                        border.color: Theme.lineAccent
                        opacity: shouldShow ? 1 : 0
                        visible: opacity > 0
                        z: 3
                        Behavior on opacity { NumberAnimation { duration: Theme.quick } }
                        Behavior on anchors.bottomMargin { NumberAnimation { duration: Theme.reveal; easing.type: Easing.OutCubic } }
                        RowLayout {
                            id: skipIntroRow
                            anchors.centerIn: parent
                            spacing: 6
                            MotionButton {
                                touch: 28; text: "跳过片头 +85s"; iconName: "next"; appearance: "primary"
                                onClicked: {
                                    library.seekBy(85)
                                    window.skipIntroDismissed = true
                                    window.showHud("next", "已跳过片头 +85s")
                                }
                            }
                            MotionButton {
                                touch: 24; iconName: "close"; appearance: "quiet"; hint: "隐藏"
                                onClicked: window.skipIntroDismissed = true
                            }
                        }
                    }

                    Rectangle {
                        id: nextUpCard
                        objectName: "nextUpCard"
                        readonly property int remainSec: Math.max(0, Math.ceil((library.media.duration || 0) - library.position))
                        readonly property bool shouldShow: library.media.state === "playing"
                                                           && !window.miniMode
                                                           && !!library.media.hasNextEpisode
                                                           && !!library.media.autoNext
                                                           && library.media.duration > 30
                                                           && remainSec > 0 && remainSec <= 12
                        anchors.right: parent.right
                        anchors.bottom: parent.bottom
                        anchors.rightMargin: window.theater ? 22 : 16
                        anchors.bottomMargin: (controls.visible ? controls.height + (window.theater ? 30 : 22) : 20)
                        width: Math.min(300, parent.width - 32)
                        implicitHeight: nextUpCol.implicitHeight + 22
                        radius: Theme.radiusMd
                        color: "#e6151821"
                        border.color: Theme.lineAccent
                        opacity: shouldShow ? 1 : 0
                        visible: opacity > 0
                        z: 3
                        Behavior on opacity { NumberAnimation { duration: Theme.reveal } }
                        Behavior on anchors.bottomMargin { NumberAnimation { duration: Theme.reveal; easing.type: Easing.OutCubic } }
                        ColumnLayout {
                            id: nextUpCol
                            anchors.fill: parent
                            anchors.margins: 11
                            spacing: 7
                            Text {
                                Layout.fillWidth: true
                                text: nextUpCard.remainSec + " 秒后自动连播 · " + (library.media.nextEpisodeName || "下一集")
                                color: Theme.text; font.family: Theme.family; font.pixelSize: 12; font.weight: Font.DemiBold
                                elide: Text.ElideRight; textFormat: Text.PlainText
                            }
                            RowLayout {
                                Layout.fillWidth: true
                                spacing: 6
                                MotionButton {
                                    touch: 28; text: "立即下一集"; iconName: "next"; appearance: "primary"
                                    onClicked: library.playNextEpisode()
                                }
                                MotionButton {
                                    touch: 28; text: "取消连播"; appearance: "quiet"
                                    onClicked: library.setAutoNextEnabled(false)
                                }
                                Item { Layout.fillWidth: true }
                            }
                        }
                    }

                    Rectangle {
                        id: controls
                        readonly property bool narrow: width < 740
                        readonly property bool tiny: width < 560
                        objectName: "playerControls"
                        anchors.left: parent.left
                        anchors.right: parent.right
                        anchors.bottom: parent.bottom
                        anchors.margins: window.theater ? 20 : window.miniMode ? 8 : 14
                        height: window.miniMode ? 56 : 68
                        radius: window.miniMode ? 14 : 20
                        color: Theme.glass
                        border.color: Theme.line
                        opacity: ["playing", "paused", "ended"].includes(library.media.state)
                                 && (window.hudAwake || library.media.state !== "playing") ? 1 : 0
                        visible: opacity > 0
                        enabled: opacity > .05
                        transform: Translate { y: 8 * (1 - controls.opacity) }
                        Behavior on opacity { NumberAnimation { duration: Theme.reveal; easing.type: Easing.OutCubic } }
                        HoverHandler {
                            id: controlsHover
                            onHoveredChanged: {
                                if (hovered) window.wakeHud()
                                else window.syncHudForMedia()
                            }
                        }
                        ColumnLayout {
                            anchors.fill: parent
                            anchors.leftMargin: 10
                            anchors.rightMargin: 10
                            anchors.topMargin: window.miniMode ? 4 : 6
                            anchors.bottomMargin: window.miniMode ? 6 : 8
                            spacing: window.miniMode ? 2 : 4
                            MotionSlider {
                                id: progress
                                objectName: "progressSlider"
                                property real requestedPosition: -1
                                Layout.fillWidth: true
                                Layout.preferredHeight: window.miniMode ? 12 : 16
                                from: 0; to: Math.max(1, library.media.duration)
                                bufferedRatio: library.media.duration > 0 ? Math.min(1, library.bufferedPosition / library.media.duration) : 0
                                enabled: library.media.duration > 0 && library.media.state !== "ended" && !library.media.switching
                                Accessible.name: "播放进度"
                                onMoved: {
                                    if (pressed) requestedPosition = value
                                    else library.seek(value)
                                    window.wakeHud()
                                }
                                onPressedChanged: {
                                    if (!pressed) {
                                        if (requestedPosition >= 0) {
                                            const target = requestedPosition
                                            requestedPosition = -1
                                            library.seek(target)
                                            value = target
                                        }
                                        window.syncHudForMedia()
                                    }
                                }
                                Binding { target: progress; property: "value"; value: library.position; when: !progress.pressed; restoreMode: Binding.RestoreNone }
                                HoverHandler {
                                    id: progressHover
                                    enabled: progress.enabled
                                }
                                Rectangle {
                                    id: progressHoverBubble
                                    objectName: "progressHoverBubble"
                                    readonly property real hoverRatio: Math.max(0, Math.min(1, (progressHover.point.position.x - progress.leftPadding) / Math.max(1, progress.availableWidth)))
                                    visible: progressHover.hovered && progress.enabled && library.media.duration > 0
                                    x: Math.max(0, Math.min(progress.width - width, progressHover.point.position.x - width / 2))
                                    y: -height - 8
                                    readonly property real targetTime: hoverRatio * library.media.duration
                                    onTargetTimeChanged: if (visible) previewDelay.restart()
                                    onVisibleChanged: {
                                        if (visible) previewDelay.restart()
                                        else { previewDelay.stop(); library.hideThumbnail() }
                                    }
                                    Timer {
                                        id: previewDelay
                                        interval: 220
                                        onTriggered: if (progressHoverBubble.visible) library.previewAt(progressHoverBubble.targetTime)
                                    }
                                    width: thumb.visible ? 182 : hoverTimeLabel.implicitWidth + 14
                                    height: thumb.visible ? 126 : 24
                                    Image {
                                        id: thumb
                                        x: 3; y: 3; width: 176; height: 99
                                        source: library.thumbnailUrl
                                        visible: source.toString().length > 0 && status === Image.Ready
                                        cache: false
                                    }
                                    radius: 8
                                    color: "#e610131a"
                                    border.color: Theme.lineStrong
                                    Text {
                                        id: hoverTimeLabel
                                        anchors.horizontalCenter: parent.horizontalCenter
                                        anchors.bottom: parent.bottom; anchors.bottomMargin: 5
                                        text: window.timeText(progressHoverBubble.hoverRatio * library.media.duration)
                                        color: Theme.text
                                        font.family: Theme.monoFamily
                                        font.pixelSize: 11
                                    }
                                }
                            }
                            RowLayout {
                                Layout.fillWidth: true
                                spacing: 5
                                MotionButton {
                                    visible: !window.miniMode && !controls.tiny && !!library.media.hasPrevEpisode
                                    touch: 30; iconName: "prev"; appearance: "quiet"; hint: "上一集"
                                    onClicked: library.playPrevEpisode()
                                }
                                MotionButton {
                                    objectName: "pauseButton"
                                    touch: window.miniMode ? 28 : 34
                                    iconName: library.media.state === "ended" ? "replay" : library.media.state === "paused" ? "play" : "pause"
                                    hint: library.media.state === "ended" ? "重播" : library.media.state === "paused" ? "继续" : "暂停"
                                    appearance: "primary"
                                    onClicked: library.togglePause()
                                }
                                MotionButton {
                                    visible: !!library.media.hasNextEpisode
                                    touch: window.miniMode ? 28 : 30; iconName: "next"; appearance: "quiet"; hint: "下一集"
                                    onClicked: library.playNextEpisode()
                                }
                                MotionButton {
                                    visible: !window.miniMode && !controls.narrow
                                    touch: 30; iconName: "stop"; appearance: "quiet"; hint: "停止播放"; onClicked: library.stopPlayback()
                                }
                                Text {
                                    Layout.leftMargin: 2
                                    Layout.minimumWidth: window.miniMode ? 52 : 94
                                    text: window.timeText(progress.pressed ? progress.value : library.position)
                                          + (window.miniMode ? "" : " / " + (library.media.duration ? window.timeText(library.media.duration) : "--:--"))
                                    color: Theme.muted
                                    font.family: Theme.monoFamily
                                    font.pixelSize: 11
                                }
                                Rectangle {
                                    visible: !window.miniMode && !controls.narrow && !!library.media.hwaccel
                                    Layout.preferredHeight: 18
                                    Layout.preferredWidth: hwTag.implicitWidth + 10
                                    radius: 9
                                    color: Theme.okSoft
                                    Text {
                                        id: hwTag
                                        anchors.centerIn: parent
                                        text: "GPU"
                                        color: Theme.ok
                                        font.family: Theme.monoFamily; font.pixelSize: 10; font.weight: Font.DemiBold
                                    }
                                }
                                Text {
                                    Layout.fillWidth: true; Layout.leftMargin: 4
                                    text: library.media.message || library.media.title
                                    color: library.media.message ? Theme.danger : Theme.text
                                    font.family: Theme.family; font.pixelSize: 12; elide: Text.ElideRight
                                }
                                MotionButton {
                                    visible: !window.miniMode && (library.media.episodes || []).length > 1
                                    touch: 30; text: controls.narrow ? "" : "选集"; iconName: "list"; appearance: "quiet"
                                    activeDot: window.episodeDrawerOpen
                                    hint: "在播放器内切换剧集"
                                    onClicked: window.episodeDrawerOpen = !window.episodeDrawerOpen
                                }
                                MotionButton {
                                    visible: !window.miniMode && !controls.tiny
                                    touch: 30; appearance: "quiet"; iconName: library.volume ? "volume" : "mute"
                                    hint: library.volume > 100 ? ("音量增益 " + library.volume + "%（点击静音）") : (library.volume ? "静音" : "恢复音量")
                                    activeDot: library.volume > 100
                                    onClicked: {
                                        if (library.volume) { window.previousVolume = library.volume; library.setVolume(0) }
                                        else library.setVolume(window.previousVolume)
                                    }
                                }
                                MotionSlider {
                                    id: volumeSlider
                                    visible: !window.miniMode && !controls.narrow
                                    Layout.preferredWidth: 74; from: 0; to: 200; value: library.volume
                                    Accessible.name: "音量（最高 200% 增益）"
                                    onMoved: { library.setVolume(Math.round(value)); window.wakeHud() }
                                    onPressedChanged: if (!pressed) window.syncHudForMedia()
                                }
                                MotionButton {
                                    objectName: "speedButton"
                                    visible: !window.miniMode
                                    touch: 30
                                    text: String(library.media.rate) + "x"
                                    hint: "点击切换倍速，长按 → 临时加速"
                                    appearance: "quiet"
                                    activeDot: Math.abs(library.media.rate - 1.0) >= 0.01
                                    onClicked: {
                                        const rates = [1.0, 1.25, 1.5, 2.0, 0.75]
                                        const idx = rates.findIndex(function(r) { return Math.abs(r - library.media.rate) < 0.02 })
                                        const nextRate = rates[(idx + 1) % rates.length]
                                        library.setPlaybackRate(nextRate)
                                        window.showHud("play", String(nextRate) + "x 倍速")
                                    }
                                }
                                MotionButton {
                                    visible: !window.miniMode && !controls.narrow
                                    touch: 30; iconName: "aspect"; appearance: "quiet"
                                    activeDot: window.aspectMode !== 0
                                    hint: "画面比例：" + window.aspectLabels[window.aspectMode] + " (A)"
                                    onClicked: window.cycleAspectMode()
                                }
                                MotionButton {
                                    visible: !window.miniMode && !controls.narrow && !!library.media.canCast
                                    touch: 30; iconName: "cast"; appearance: "quiet"
                                    hint: "DLNA 投屏到电视或复制流直链"
                                    onClicked: dlnaDialog.open()
                                }
                                MotionButton {
                                    objectName: "downloadPlayingButton"
                                    visible: !window.miniMode && !controls.narrow && !!library.media.canDownload
                                    touch: 30; iconName: "download"
                                    hint: "下载当前播放视频到本地"
                                    appearance: "quiet"
                                    onClicked: library.downloadPlaying()
                                }
                                MotionButton {
                                    objectName: "subtitleButton"
                                    visible: !window.miniMode
                                    touch: 30; iconName: "captions"
                                    hint: library.subtitles.active ? "字幕与音轨（已开启）" : "字幕与音轨设置"
                                    appearance: "quiet"
                                    activeDot: library.subtitles.active
                                    onClicked: subtitleDialog.open()
                                }
                                MotionButton {
                                    objectName: "pipButton"
                                    touch: window.miniMode ? 28 : 30; iconName: "pip"; appearance: "quiet"
                                    activeDot: window.miniMode
                                    hint: window.miniMode ? "退出置顶小窗 (P)" : "置顶小窗播放 (P)"
                                    onClicked: window.toggleMiniMode()
                                }
                                MotionButton {
                                    objectName: "fullscreenButton"
                                    visible: !window.miniMode
                                    touch: 30; appearance: "quiet"; iconName: window.theater ? "exitFull" : "fullscreen"
                                    hint: window.theater ? "退出全屏" : "全屏（F11）"
                                    onClicked: window.toggleTheater()
                                }
                            }
                        }
                    }

                    Rectangle {
                        id: inPlayerEpisodeDrawer
                        objectName: "inPlayerEpisodeDrawer"
                        readonly property bool active: window.episodeDrawerOpen && (library.media.episodes || []).length > 1 && !window.miniMode
                        property bool reverseOrder: false
                        anchors.top: parent.top
                        anchors.bottom: parent.bottom
                        anchors.right: parent.right
                        width: Math.min(276, parent.width * 0.45)
                        radius: Theme.radiusLg
                        color: "#eb151821"
                        border.color: Theme.lineStrong
                        opacity: active ? 1 : 0
                        visible: opacity > 0
                        z: 4
                        Behavior on opacity { NumberAnimation { duration: Theme.quick } }
                        ColumnLayout {
                            anchors.fill: parent
                            anchors.margins: 14
                            spacing: 10
                            RowLayout {
                                Layout.fillWidth: true
                                spacing: 4
                                Text {
                                    Layout.fillWidth: true
                                    text: "选集 (" + ((library.media.episodeIndex || 0) + 1) + "/" + (library.media.episodes || []).length + ")"
                                    color: Theme.text; font.family: Theme.family; font.pixelSize: 14; font.weight: Font.DemiBold
                                }
                                MotionButton {
                                    touch: 26; text: "自动连播"; appearance: "quiet"
                                    activeDot: !!library.media.autoNext
                                    hint: library.media.autoNext ? "已开启自动连播下一集" : "已关闭自动连播"
                                    onClicked: library.setAutoNextEnabled(!library.media.autoNext)
                                }
                                MotionButton {
                                    touch: 26; text: inPlayerEpisodeDrawer.reverseOrder ? "倒序" : "正序"; appearance: "quiet"
                                    activeDot: inPlayerEpisodeDrawer.reverseOrder
                                    onClicked: inPlayerEpisodeDrawer.reverseOrder = !inPlayerEpisodeDrawer.reverseOrder
                                }
                                MotionButton {
                                    touch: 26; iconName: "close"; appearance: "quiet"
                                    onClicked: window.episodeDrawerOpen = false
                                }
                            }
                            ListView {
                                Layout.fillWidth: true
                                Layout.fillHeight: true
                                clip: true
                                spacing: 5
                                model: (library.media.episodes || []).length
                                ScrollBar.vertical: SlimScrollBar {}
                                delegate: Rectangle {
                                    required property int index
                                    readonly property int epIdx: inPlayerEpisodeDrawer.reverseOrder
                                                                 ? ((library.media.episodes || []).length - 1 - index)
                                                                 : index
                                    readonly property string epLabel: (library.media.episodes || [])[epIdx] || ""
                                    readonly property bool isCurrent: epIdx === library.media.episodeIndex
                                    width: ListView.view.width - 6
                                    height: 36
                                    radius: Theme.radiusSm
                                    color: isCurrent ? Theme.accentSoft : epDrawerMouse.containsMouse ? Theme.hovered : Theme.elevated
                                    border.width: isCurrent ? 1 : 0
                                    border.color: Theme.lineAccent
                                    RowLayout {
                                        anchors.fill: parent
                                        anchors.leftMargin: 12
                                        anchors.rightMargin: 10
                                        Text {
                                            Layout.fillWidth: true
                                            text: epLabel
                                            color: isCurrent ? Theme.accent : Theme.text
                                            font.family: Theme.family; font.pixelSize: 12
                                            font.weight: isCurrent ? Font.DemiBold : Font.Normal
                                            elide: Text.ElideRight; textFormat: Text.PlainText
                                        }
                                        Text {
                                            visible: isCurrent
                                            text: "播放中"
                                            color: Theme.accent; font.family: Theme.family; font.pixelSize: 10; font.weight: Font.DemiBold
                                        }
                                    }
                                    MouseArea {
                                        id: epDrawerMouse
                                        anchors.fill: parent
                                        hoverEnabled: true
                                        cursorShape: Qt.PointingHandCursor
                                        onClicked: {
                                            window.episodeDrawerOpen = false
                                            if (!isCurrent) library.playRouteEpisode(epIdx)
                                        }
                                    }
                                }
                            }
                        }
                    }

                    MotionButton {
                        objectName: "closeVideoButton"
                        anchors.top: parent.top
                        anchors.right: parent.right
                        anchors.margins: window.theater ? 18 : window.miniMode ? 8 : 14
                        touch: window.miniMode ? 28 : 34
                        iconName: "close"
                        text: window.miniMode ? "" : (library.media.state === "idle" ? "关闭详情" : "关闭视频")
                        hint: library.media.state === "idle" ? "清空当前影片详情" : "停止播放并清空画面"
                        enabled: !window.episodeDrawerOpen && stage.hasContent && (window.hudAwake || library.media.state !== "playing")
                        opacity: enabled ? 1 : 0
                        visible: opacity > 0
                        Behavior on opacity { NumberAnimation { duration: Theme.quick } }
                        HoverHandler {
                            id: closeHover
                            onHoveredChanged: {
                                if (hovered) window.wakeHud()
                                else window.syncHudForMedia()
                            }
                        }
                        onClicked: {
                            library.closeVideo()
                            if (window.miniMode) window.toggleMiniMode()
                            else if (window.theater) window.toggleTheater()
                        }
                    }

                    Rectangle {
                        anchors.fill: parent
                        visible: !window.compactPlayer
                        color: "transparent"
                        radius: Theme.radiusLg
                        border.color: Theme.line
                        z: 4
                    }
                }

                Loader {
                    id: filmTools
                    objectName: "filmTools"
                    Layout.fillWidth: true
                    active: !window.compactPlayer && library.selection.key.length > 0 && library.media.state !== "idle"
                    visible: active
                    sourceComponent: Component {
                        Rectangle {
                            implicitHeight: rack.implicitHeight + 24
                            color: Theme.panel
                            radius: Theme.radiusLg
                            border.color: Theme.line
                            opacity: 0
                            NumberAnimation on opacity { from: 0; to: 1; duration: Theme.reveal }
                            ColumnLayout {
                                id: rack
                                readonly property bool narrow: width < 690
                                enabled: !library.media.switching && !library.media.recovering
                                anchors.fill: parent; anchors.margins: 12
                                spacing: 9
                                RowLayout {
                                    Layout.fillWidth: true
                                    Text {
                                        Layout.fillWidth: true
                                        text: library.selection.title; elide: Text.ElideRight
                                        color: Theme.text; font.family: Theme.family; font.pixelSize: 16; font.weight: Font.DemiBold
                                    }
                                    MotionButton {
                                        touch: 28
                                        iconName: library.selection.isFavorite ? "starFill" : "star"
                                        text: library.selection.isFavorite ? "已收藏" : "收藏"
                                        appearance: "quiet"
                                        onClicked: library.toggleFavorite()
                                    }
                                    SpinRing { Layout.preferredWidth: 16; Layout.preferredHeight: 16; running: library.selection.pending }
                                    Text {
                                        Layout.maximumWidth: rack.width * .42
                                        text: library.selection.pending ? "正在获取播放线路…" : library.selection.status || library.selection.meta
                                        elide: Text.ElideRight; color: library.selection.status ? Theme.danger : Theme.muted; font.family: Theme.family; font.pixelSize: 11
                                    }
                                }
                                RowLayout {
                                    Layout.fillWidth: true
                                    spacing: 8
                                    Picker {
                                        objectName: "sourcePicker"
                                        Layout.fillWidth: true; Layout.minimumWidth: 75
                                        Accessible.name: "片源"; placeholder: "片源"
                                        model: library.selection.providers; currentIndex: library.selection.sourceIndex
                                        onActivated: index => library.switchSource(library.selection.providerIds[index])
                                    }
                                    Picker {
                                        objectName: "linePicker"
                                        Layout.fillWidth: true; Layout.minimumWidth: 75
                                        Accessible.name: "线路"; placeholder: "线路"
                                        enabled: count > 0; model: library.selection.lines; currentIndex: library.selection.lineIndex
                                        onActivated: index => library.switchLine(index)
                                    }
                                    Picker {
                                        objectName: "episodePicker"
                                        Layout.fillWidth: true; Layout.minimumWidth: 75
                                        Accessible.name: "剧集"; placeholder: "剧集"
                                        enabled: count > 0; model: library.selection.episodes; currentIndex: library.selection.episodeIndex
                                        onActivated: index => library.playEpisode(index)
                                    }
                                    MotionButton {
                                        objectName: "playSelectionButton"
                                        touch: 36
                                        text: rack.narrow ? "" : "播放正片"; iconName: "play"
                                        hint: "播放正片"; appearance: "primary"
                                        enabled: library.selection.episodeIndex >= 0
                                        onClicked: library.playSelection()
                                    }
                                    MotionButton {
                                        objectName: "downloadSelectionButton"
                                        touch: 36
                                        text: rack.narrow ? "" : "下载"; iconName: "download"; appearance: "quiet"
                                        hint: "下载当前选中剧集为本地 MP4"
                                        enabled: library.selection.episodeIndex >= 0
                                        onClicked: library.downloadSelection()
                                    }
                                    MotionButton {
                                        touch: 36
                                        text: rack.narrow ? "" : "投屏"; iconName: "cast"
                                        hint: "投屏"; appearance: "quiet"
                                        visible: !!library.selection.canCast && !library.selection.pending
                                        onClicked: dlnaDialog.open()
                                    }
                                    MotionButton {
                                        objectName: "openSourcePageButton"
                                        touch: 36
                                        text: rack.narrow ? "" : "来源网页"; iconName: "link"
                                        appearance: "quiet"
                                        hint: "在默认浏览器中打开原站点页面"
                                        visible: !!library.selection.pageUrl && !library.selection.pending
                                        onClicked: library.openSourcePage()
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    Rectangle {
        id: toast
        z: 2
        anchors.horizontalCenter: parent.horizontalCenter
        anchors.bottom: parent.bottom
        anchors.bottomMargin: window.toastText ? 28 : 16
        width: Math.min(window.width - 40, toastLabel.implicitWidth + 32)
        height: toastLabel.implicitHeight + 20
        color: Theme.panel; border.color: Theme.lineStrong; radius: height / 2
        opacity: window.toastText.length ? 1 : 0
        visible: opacity > 0
        Behavior on opacity { NumberAnimation { duration: Theme.reveal } }
        Behavior on anchors.bottomMargin { NumberAnimation { duration: Theme.reveal; easing.type: Easing.OutCubic } }
        Text { id: toastLabel; anchors.centerIn: parent; text: window.toastText; color: Theme.text; font.family: Theme.family; font.pixelSize: 12 }
    }

    Repeater {
        model: [Qt.LeftEdge, Qt.RightEdge, Qt.TopEdge, Qt.BottomEdge, Qt.LeftEdge | Qt.TopEdge, Qt.RightEdge | Qt.TopEdge,
                Qt.LeftEdge | Qt.BottomEdge, Qt.RightEdge | Qt.BottomEdge]
        MouseArea {
            required property int modelData
            readonly property bool horizontalEdge: (modelData & (Qt.TopEdge | Qt.BottomEdge)) !== 0
            readonly property bool verticalEdge: (modelData & (Qt.LeftEdge | Qt.RightEdge)) !== 0
            z: 5
            visible: window.visibility === Window.Windowed
            width: verticalEdge ? 6 : window.width - 12
            height: horizontalEdge ? 6 : window.height - 12
            x: modelData & Qt.RightEdge ? window.width - width : verticalEdge ? 0 : 6
            y: modelData & Qt.BottomEdge ? window.height - height : horizontalEdge ? 0 : 6
            cursorShape: horizontalEdge && verticalEdge
                         ? (modelData === (Qt.LeftEdge | Qt.TopEdge) || modelData === (Qt.RightEdge | Qt.BottomEdge) ? Qt.SizeFDiagCursor : Qt.SizeBDiagCursor)
                         : verticalEdge ? Qt.SizeHorCursor : Qt.SizeVerCursor
            onPressed: library.resizeWindow(modelData)
        }
    }
}
