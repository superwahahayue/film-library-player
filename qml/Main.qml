import QtQuick
import QtQuick.Window
import QtQuick.Controls.Basic
import QtQuick.Dialogs
import QtQuick.Layouts

ApplicationWindow {
    id: window
    objectName: "filmWindow"
    title: "片库播放器"
    visible: true
    width: Math.min(1300, Screen.desktopAvailableWidth - 44)
    height: Math.min(820, Screen.desktopAvailableHeight - 55)
    minimumWidth: 880
    minimumHeight: 590
    flags: Qt.Window | Qt.FramelessWindowHint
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
    property bool wasMaximized: false
    property bool hudAwake: true
    property point hudPointer: Qt.point(-1, -1)
    property int previousVolume: 75
    property string toastText: ""
    property real opening: 0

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
        if (theater) {
            if (wasMaximized) showMaximized()
            else showNormal()
        } else {
            wasMaximized = visibility === Window.Maximized
            showFullScreen()
        }
        wakeHud()
    }

    function wakeHud() {
        hudAwake = true
        if (theater && library.media.state === "playing") hudTimer.restart()
        else hudTimer.stop()
    }

    function observePointer(position) {
        if (Math.abs(position.x - hudPointer.x) + Math.abs(position.y - hudPointer.y) >= 1) {
            hudPointer = position
            wakeHud()
        }
    }

    function submitSearch() {
        if (library.runSearch(searchField.text, ["auto", "title", "code"][searchMode.currentIndex]))
            searchResults.forceActiveFocus()
    }

    Component.onCompleted: openAnimation.start()
    NumberAnimation { id: openAnimation; target: window; property: "opening"; from: 0; to: 1; duration: 390; easing.type: Easing.OutCubic }
    Timer {
        id: hudTimer
        interval: 2200
        onTriggered: {
            if (progress.pressed || volumeSlider.pressed) restart()
            else window.hudAwake = false
        }
    }
    Timer { id: toastTimer; interval: 3400; onTriggered: window.toastText = "" }
    Connections {
        target: library
        function onNotice(message) { window.toastText = message; toastTimer.restart() }
        function onMediaChanged() { window.wakeHud() }
    }

    Shortcut { sequence: "Ctrl+K"; enabled: !window.theater && !sourceSheet.opened && !linkDialog.opened; onActivated: searchField.forceActiveFocus() }
    Shortcut { sequence: "Ctrl+O"; onActivated: fileDialog.open() }
    Shortcut { sequence: "Ctrl+L"; onActivated: linkDialog.open() }
    Shortcut { sequence: "F11"; onActivated: window.toggleTheater() }
    Shortcut { sequence: "Esc"; enabled: window.theater && !sourceSheet.opened && !linkDialog.opened; onActivated: window.toggleTheater() }
    Shortcut {
        sequence: "Space"
        enabled: !searchField.activeFocus && !searchResults.activeFocus && !sourceSheet.opened && !linkDialog.opened
                 && ["playing", "paused", "ended"].includes(library.media.state)
        onActivated: library.togglePause()
    }

    FileDialog {
        id: fileDialog
        objectName: "videoFileDialog"
        title: "打开本地视频"
        nameFilters: ["视频文件 (*.mp4 *.mkv *.mov *.webm *.avi *.flv *.ts *.m3u8 *.mpg *.mpeg)", "所有文件 (*)"]
        onAccepted: library.openFile(selectedFile)
    }
    Overlay.modal: Rectangle {
        color: "#ad08090d"
        Behavior on opacity { NumberAnimation { duration: Theme.reveal } }
    }
    SourceSheet { id: sourceSheet; parent: Overlay.overlay }
    LinkDialog { id: linkDialog; parent: Overlay.overlay }

    ColumnLayout {
        anchors.fill: parent
        spacing: 0

        Rectangle {
            id: topBar
            visible: !window.theater
            Layout.fillWidth: true
            Layout.preferredHeight: 58
            color: Theme.rail
            opacity: window.opening
            Rectangle { anchors.bottom: parent.bottom; width: parent.width; height: 1; color: Theme.line }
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
                anchors.rightMargin: 14
                spacing: 11
                Rectangle {
                    Layout.preferredWidth: 32; Layout.preferredHeight: 32; radius: 11
                    color: Theme.accent
                    Glyph { anchors.centerIn: parent; width: 20; height: 20; name: "play"; ink: Theme.accentInk }
                }
                Text {
                    text: "片库播放器"; color: Theme.text; font.family: Theme.family; font.pixelSize: 17; font.weight: Font.DemiBold
                }
                Item { Layout.fillWidth: true }
                MotionButton { objectName: "manageSources"; text: "片源管理"; iconName: "layers"; appearance: "quiet"; onClicked: sourceSheet.open() }
                MotionButton { text: "打开文件"; iconName: "folder"; hint: "Ctrl+O"; appearance: "quiet"; onClicked: fileDialog.open() }
                MotionButton { text: "播放链接"; iconName: "link"; hint: "Ctrl+L"; appearance: "quiet"; onClicked: linkDialog.open() }
                Rectangle { Layout.preferredWidth: 1; Layout.preferredHeight: 22; color: Theme.line }
                RowLayout {
                    spacing: 0
                    MotionButton { touch: 34; appearance: "quiet"; iconName: "minimize"; hint: "最小化"; onClicked: window.showMinimized() }
                    MotionButton {
                        touch: 34; appearance: "quiet"
                        iconName: window.visibility === Window.Maximized ? "restore" : "maximize"
                        hint: window.visibility === Window.Maximized ? "还原" : "最大化"
                        onClicked: window.toggleMaximized()
                    }
                    MotionButton { touch: 34; appearance: "close"; iconName: "close"; hint: "关闭播放器"; onClicked: window.close() }
                }
            }
        }

        RowLayout {
            id: workspace
            Layout.fillWidth: true
            Layout.fillHeight: true
            Layout.margins: window.theater ? 0 : 18
            spacing: window.theater ? 0 : 16
            opacity: window.opening
            transform: Translate { y: 12 * (1 - window.opening) }

            Rectangle {
                id: sidebar
                visible: !window.theater
                Layout.fillHeight: true
                Layout.preferredWidth: window.width < 1050 ? 270 : 315
                radius: 18
                color: Theme.rail
                border.color: Theme.line

                ColumnLayout {
                    anchors.fill: parent
                    anchors.margins: 16
                    spacing: 13
                    RowLayout {
                        Layout.fillWidth: true
                        Text { text: "搜索片库"; color: Theme.text; font.family: Theme.family; font.pixelSize: 22; font.weight: Font.DemiBold }
                        Item { Layout.fillWidth: true }
                        Picker {
                            id: searchMode
                            objectName: "searchMode"
                            Accessible.name: "搜索方式"
                            Layout.preferredWidth: 78
                            Layout.preferredHeight: 32
                            model: ["自动", "片名", "番号"]
                            currentIndex: 0
                        }
                    }
                    RowLayout {
                        Layout.fillWidth: true
                        spacing: 7
                        TextField {
                            id: searchField
                            objectName: "searchField"
                            Layout.fillWidth: true
                            Layout.preferredHeight: 43
                            Layout.minimumWidth: 120
                            font.family: Theme.family
                            font.pixelSize: 13
                            color: Theme.text
                            selectionColor: Theme.selected
                            selectedTextColor: Theme.text
                            placeholderText: ["片名或番号", "输入片名", "例如 ABC-123"][searchMode.currentIndex]
                            placeholderTextColor: Theme.subdued
                            selectByMouse: true
                            leftPadding: 35
                            rightPadding: 7
                            onAccepted: window.submitSearch()
                            background: Rectangle {
                                radius: 11; color: Theme.canvas
                                border.color: searchField.activeFocus ? Theme.accent : Theme.line
                                Behavior on border.color { ColorAnimation { duration: Theme.quick } }
                                Glyph { anchors.left: parent.left; anchors.leftMargin: 10; anchors.verticalCenter: parent.verticalCenter; name: "search"; ink: searchField.activeFocus ? Theme.accent : Theme.muted }
                            }
                        }
                        MotionButton { objectName: "searchButton"; touch: 43; text: "搜索"; appearance: "primary"; onClicked: window.submitSearch() }
                    }

                    RowLayout {
                        Layout.fillWidth: true
                        Text {
                            Layout.fillWidth: true
                            text: library.searchState.busy
                                  ? "正在查询 " + library.searchState.done + " / " + library.searchState.total
                                  : library.searchState.searched
                                    ? searchResults.count + " 部结果" + (library.searchState.errors ? "  ·  " + library.searchState.errors + " 个源查询失败" : "")
                                    : "已启用 " + library.enabledCount + " 个片源"
                            color: Theme.muted; font.family: Theme.family; font.pixelSize: 12; elide: Text.ElideRight
                        }
                        BusyIndicator { Layout.preferredHeight: 21; Layout.preferredWidth: 21; running: library.searchState.busy; visible: running }
                    }
                    Rectangle {
                        Layout.fillWidth: true; Layout.preferredHeight: 2; radius: 1
                        color: Theme.line
                        opacity: library.searchState.busy ? 1 : .45
                        Behavior on opacity { NumberAnimation { duration: Theme.quick } }
                        Rectangle {
                            width: parent.width * (library.searchState.busy && library.searchState.total ? library.searchState.done / library.searchState.total : 0)
                            height: parent.height; radius: 1; color: Theme.accent
                            Behavior on width { NumberAnimation { duration: Theme.reveal; easing.type: Easing.OutCubic } }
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
                            spacing: 6
                            clip: true
                            keyNavigationEnabled: true
                            Keys.onReturnPressed: if (currentItem) library.selectFilm(currentItem.filmKey)
                            add: Transition {
                                NumberAnimation { property: "opacity"; from: 0; to: 1; duration: Theme.reveal }
                                NumberAnimation { property: "scale"; from: .97; to: 1; duration: Theme.reveal; easing.type: Easing.OutCubic }
                            }
                            displaced: Transition { NumberAnimation { properties: "y"; duration: 145; easing.type: Easing.OutCubic } }
                            ScrollBar.vertical: ScrollBar { policy: ScrollBar.AsNeeded }
                            delegate: ItemDelegate {
                                id: resultRow
                                required property string filmKey
                                required property string filmTitle
                                required property string filmYear
                                required property string filmKind
                                required property string filmCode
                                required property int providerCount
                                readonly property bool selected: library.selection.key === filmKey
                                width: ListView.view.width - 5
                                implicitHeight: 60
                                padding: 9
                                hoverEnabled: true
                                Accessible.name: filmTitle + "，" + providerCount + " 个片源"
                                HoverHandler { cursorShape: Qt.PointingHandCursor }
                                background: Rectangle {
                                    radius: 12
                                    color: resultRow.selected ? Theme.selected : resultRow.hovered ? Theme.elevated : "transparent"
                                    border.color: resultRow.selected ? "#644b37" : resultRow.visualFocus ? Theme.accent : "transparent"
                                    Behavior on color { ColorAnimation { duration: Theme.quick } }
                                }
                                onClicked: library.selectFilm(filmKey)
                                contentItem: RowLayout {
                                    spacing: 9
                                    Rectangle {
                                        Layout.preferredWidth: 33; Layout.preferredHeight: 37; radius: 8
                                        color: resultRow.selected ? "#57402e" : Theme.elevated
                                        Glyph { anchors.centerIn: parent; name: "film"; ink: resultRow.selected ? Theme.accent : Theme.muted }
                                    }
                                    ColumnLayout {
                                        spacing: 3; Layout.fillWidth: true
                                        Text {
                                            Layout.fillWidth: true; text: resultRow.filmTitle; color: Theme.text
                                            font.family: Theme.family; font.pixelSize: 13; font.weight: Font.DemiBold; elide: Text.ElideRight
                                        }
                                        Text {
                                            Layout.fillWidth: true
                                            text: [resultRow.filmCode, resultRow.filmYear, resultRow.filmKind, resultRow.providerCount + " 个片源"].filter(Boolean).join("  ·  ")
                                            color: Theme.subdued; font.family: Theme.family; font.pixelSize: 11; elide: Text.ElideRight
                                        }
                                    }
                                    Glyph { name: "arrow"; width: 16; height: 16; ink: resultRow.selected ? Theme.accent : Theme.subdued }
                                }
                            }
                        }

                        ColumnLayout {
                            anchors.top: parent.top
                            anchors.topMargin: 25
                            anchors.left: parent.left
                            anchors.right: parent.right
                            spacing: 10
                            opacity: searchResults.count === 0 ? 1 : 0
                            visible: opacity > 0
                            Behavior on opacity { NumberAnimation { duration: Theme.reveal } }
                            Rectangle {
                                Layout.preferredWidth: 42; Layout.preferredHeight: 42; radius: 13; color: Theme.elevated
                                Glyph { anchors.centerIn: parent; name: library.searchState.busy ? "layers" : "film"; ink: Theme.accent }
                            }
                            Text {
                                text: library.searchState.busy ? "正在找片"
                                      : library.searchState.errors > 0 && library.searchState.errors === library.searchState.total ? "所有片源查询失败"
                                      : library.searchState.searched ? "未找到匹配影片" : "按片名或番号查找"
                                color: Theme.text; font.family: Theme.family; font.pixelSize: 15; font.weight: Font.DemiBold
                            }
                            Text {
                                Layout.fillWidth: true
                                text: library.searchState.busy ? "各片源返回的结果会陆续出现。"
                                      : library.searchState.errors > 0 && library.searchState.errors === library.searchState.total ? "检查网络或代理，然后重试。可在片源管理中查看失败原因。"
                                      : library.searchState.code ? "当前片源未返回 " + library.searchState.code + " 的匹配结果。"
                                      : library.searchState.searched ? "试试简短片名或常用译名。"
                                      : library.enabledCount ? "例如 ABC-123，也可以输入 ABC123。"
                                      : "导入或启用片源后即可搜索。"
                                color: Theme.muted; font.family: Theme.family; font.pixelSize: 12; wrapMode: Text.Wrap
                            }
                        }
                    }
                }
            }

            ColumnLayout {
                Layout.fillHeight: true
                Layout.fillWidth: true
                spacing: window.theater ? 0 : 12

                Rectangle {
                    id: stage
                    objectName: "playerStage"
                    Layout.fillWidth: true
                    Layout.fillHeight: true
                    color: Theme.dark
                    radius: window.theater ? 0 : 19
                    clip: true
                    border.color: window.theater ? Theme.dark : Theme.line
                    readonly property bool playbackVisible: library.frameUrl.length > 0
                    readonly property bool working: library.media.state === "loading" || (!playbackVisible && library.media.state === "playing")
                    readonly property bool hasContent: library.media.state !== "idle" || library.selection.key.length > 0

                    Image {
                        anchors.fill: parent
                        fillMode: Image.PreserveAspectCrop
                        source: library.coverUrl
                        opacity: stage.playbackVisible ? 0 : 1
                        visible: opacity > 0
                        Behavior on opacity { NumberAnimation { duration: 295; easing.type: Easing.OutCubic } }
                    }
                    Rectangle {
                        anchors.fill: parent
                        opacity: stage.playbackVisible ? 0 : 1
                        visible: opacity > 0
                        gradient: Gradient {
                            orientation: Gradient.Horizontal
                            GradientStop { position: 0.0; color: "#e80d0e13" }
                            GradientStop { position: .51; color: "#5d0d0e13" }
                            GradientStop { position: 1.0; color: "#140d0e13" }
                        }
                        Behavior on opacity { NumberAnimation { duration: 295 } }
                    }
                    Image {
                        objectName: "videoFrame"
                        anchors.fill: parent
                        source: library.frameUrl
                        cache: false
                        retainWhileLoading: true
                        fillMode: Image.PreserveAspectFit
                        opacity: stage.playbackVisible ? 1 : 0
                        visible: opacity > 0
                        Behavior on opacity { NumberAnimation { duration: 250 } }
                    }

                    TapHandler { onDoubleTapped: window.toggleTheater() }
                    HoverHandler {
                        onPointChanged: if (hovered) window.observePointer(point.position)
                    }

                    ColumnLayout {
                        id: hero
                        x: Math.max(27, stage.width * .065)
                        y: Math.max(19, (stage.height - height) * .48)
                        width: Math.max(210, Math.min(430, stage.width * .69))
                        spacing: 12
                        opacity: library.media.state === "idle" ? 1 : 0
                        visible: opacity > 0
                        enabled: library.media.state === "idle"
                        transform: Translate { y: (1 - hero.opacity) * 8 }
                        Behavior on opacity { NumberAnimation { duration: Theme.reveal } }
                        Text {
                            Layout.fillWidth: true
                            text: "播放影片"
                            color: Theme.text; font.family: Theme.family
                            font.pixelSize: stage.width < 670 ? 35 : 43; font.weight: Font.DemiBold
                        }
                        Text {
                            Layout.fillWidth: true
                            text: "搜索在线片源，或打开本地视频。"
                            color: "#dbdce3"; font.family: Theme.family; font.pixelSize: 14; wrapMode: Text.Wrap
                        }
                        MotionButton {
                            Layout.topMargin: 8
                            text: "本地视频"
                            iconName: "folder"
                            appearance: "primary"
                            onClicked: fileDialog.open()
                        }
                    }

                    ColumnLayout {
                        anchors.centerIn: parent
                        width: Math.min(380, stage.width - 48)
                        spacing: 12
                        visible: opacity > 0
                        opacity: stage.working || library.media.state === "error" ? 1 : 0
                        Behavior on opacity { NumberAnimation { duration: Theme.reveal } }
                        BusyIndicator { Layout.alignment: Qt.AlignHCenter; running: stage.working; visible: running }
                        Text {
                            Layout.fillWidth: true
                            text: stage.working ? (library.media.recovering ? "正在恢复播放" : "正在打开视频…") : "暂时无法播放"
                            horizontalAlignment: Text.AlignHCenter; color: Theme.text; font.family: Theme.family; font.pixelSize: 21; font.weight: Font.DemiBold
                        }
                        Text {
                            Layout.fillWidth: true
                            text: library.media.message || library.media.title
                            horizontalAlignment: Text.AlignHCenter; color: Theme.muted; font.family: Theme.family; font.pixelSize: 13; wrapMode: Text.Wrap
                        }
                        RowLayout {
                            Layout.alignment: Qt.AlignHCenter
                            visible: library.media.state === "error"
                            MotionButton { text: "重试"; iconName: "replay"; appearance: "primary"; onClicked: library.retry() }
                            MotionButton { text: "返回"; onClicked: library.stopPlayback() }
                        }
                        MotionButton {
                            Layout.alignment: Qt.AlignHCenter
                            visible: library.media.recovering
                            text: "取消"
                            onClicked: library.stopPlayback()
                        }
                    }

                    Rectangle {
                        id: controls
                        objectName: "playerControls"
                        anchors.left: parent.left
                        anchors.right: parent.right
                        anchors.bottom: parent.bottom
                        anchors.margins: window.theater ? 18 : 10
                        height: 80
                        radius: 15
                        color: "#ed191b22"
                        border.color: Theme.line
                        opacity: ["playing", "paused", "ended"].includes(library.media.state)
                                 && (!window.theater || window.hudAwake || library.media.state !== "playing") ? 1 : 0
                        visible: opacity > 0
                        enabled: opacity > .05
                        transform: Translate { y: 8 * (1 - controls.opacity) }
                        Behavior on opacity { NumberAnimation { duration: Theme.reveal; easing.type: Easing.OutCubic } }
                        ColumnLayout {
                            anchors.fill: parent
                            anchors.margins: 8
                            spacing: 0
                            MotionSlider {
                                id: progress
                                objectName: "progressSlider"
                                property real requestedPosition: -1
                                Layout.fillWidth: true
                                Layout.preferredHeight: 16
                                from: 0; to: Math.max(1, library.media.duration)
                                enabled: library.media.duration > 0 && library.media.state !== "ended"
                                Accessible.name: "播放进度"
                                onMoved: {
                                    if (pressed) requestedPosition = value
                                    else library.seek(value)
                                    window.wakeHud()
                                }
                                onPressedChanged: if (!pressed && requestedPosition >= 0) {
                                    library.seek(requestedPosition)
                                    requestedPosition = -1
                                }
                                Binding { target: progress; property: "value"; value: library.position; when: !progress.pressed; restoreMode: Binding.RestoreNone }
                            }
                            RowLayout {
                                Layout.fillWidth: true
                                spacing: 7
                                MotionButton {
                                    objectName: "pauseButton"
                                    touch: 37
                                    iconName: library.media.state === "ended" ? "replay" : library.media.state === "paused" ? "play" : "pause"
                                    hint: library.media.state === "ended" ? "重播" : library.media.state === "paused" ? "继续" : "暂停"
                                    appearance: "primary"
                                    onClicked: library.togglePause()
                                }
                                MotionButton { touch: 34; iconName: "stop"; appearance: "quiet"; hint: "停止播放"; onClicked: library.stopPlayback() }
                                Text {
                                    text: window.timeText(progress.pressed ? progress.value : library.position) + " / " + (library.media.duration ? window.timeText(library.media.duration) : "—")
                                    color: Theme.muted; font.pixelSize: 11
                                }
                                Text {
                                    Layout.fillWidth: true; Layout.leftMargin: 5
                                    text: library.media.message || library.media.title
                                    color: library.media.message ? Theme.danger : Theme.text
                                    font.family: Theme.family; font.pixelSize: 12; elide: Text.ElideRight
                                }
                                MotionButton {
                                    touch: 32; appearance: "quiet"; iconName: library.volume ? "volume" : "mute"
                                    hint: library.volume ? "静音" : "恢复音量"
                                    onClicked: {
                                        if (library.volume) { window.previousVolume = library.volume; library.setVolume(0) }
                                        else library.setVolume(window.previousVolume)
                                    }
                                }
                                MotionSlider {
                                    id: volumeSlider
                                    Layout.preferredWidth: 76; from: 0; to: 100; value: library.volume
                                    Accessible.name: "音量"
                                    onMoved: library.setVolume(Math.round(value))
                                }
                                MotionButton {
                                    objectName: "fullscreenButton"
                                    touch: 34; appearance: "quiet"; iconName: window.theater ? "exitFull" : "fullscreen"
                                    hint: window.theater ? "退出全屏" : "全屏（F11）"
                                    onClicked: window.toggleTheater()
                                }
                            }
                        }
                    }

                    MotionButton {
                        objectName: "closeVideoButton"
                        anchors.top: parent.top
                        anchors.right: parent.right
                        anchors.margins: window.theater ? 18 : 12
                        touch: 36
                        iconName: "close"
                        text: library.media.state === "idle" ? "关闭详情" : "关闭视频"
                        enabled: stage.hasContent && (!window.theater || window.hudAwake || library.media.state !== "playing")
                        opacity: enabled ? 1 : 0
                        visible: opacity > 0
                        Behavior on opacity { NumberAnimation { duration: Theme.quick } }
                        onClicked: {
                            library.closeVideo()
                            if (window.theater) window.toggleTheater()
                        }
                    }
                }

                Loader {
                    id: filmTools
                    objectName: "filmTools"
                    Layout.fillWidth: true
                    active: !window.theater && library.selection.key.length > 0
                    visible: active
                    sourceComponent: Component {
                        Rectangle {
                            implicitHeight: rack.implicitHeight + 24
                            color: Theme.rail
                            radius: 17
                            border.color: Theme.line
                            opacity: 0
                            NumberAnimation on opacity { from: 0; to: 1; duration: Theme.reveal }
                            ColumnLayout {
                                id: rack
                                anchors.fill: parent; anchors.margins: 12
                                spacing: 8
                                RowLayout {
                                    Layout.fillWidth: true
                                    Text {
                                        Layout.fillWidth: true
                                        text: library.selection.title; elide: Text.ElideRight
                                        color: Theme.text; font.family: Theme.family; font.pixelSize: 17; font.weight: Font.DemiBold
                                    }
                                    BusyIndicator { Layout.preferredWidth: 20; Layout.preferredHeight: 20; running: library.selection.pending; visible: running }
                                    Text {
                                        Layout.maximumWidth: rack.width * .5
                                        text: library.selection.pending ? "正在获取播放线路…" : library.selection.status || library.selection.meta
                                        elide: Text.ElideRight; color: library.selection.status ? Theme.danger : Theme.muted; font.family: Theme.family; font.pixelSize: 11
                                    }
                                }
                                RowLayout {
                                    Layout.fillWidth: true
                                    spacing: 7
                                    Picker {
                                        objectName: "sourcePicker"
                                        Layout.fillWidth: true; Layout.minimumWidth: 75
                                        Accessible.name: "片源"; placeholder: "片源"
                                        model: library.selection.providers; currentIndex: library.selection.sourceIndex
                                        onActivated: index => library.selectSource(index)
                                    }
                                    Picker {
                                        objectName: "linePicker"
                                        Layout.fillWidth: true; Layout.minimumWidth: 75
                                        Accessible.name: "线路"; placeholder: "线路"
                                        enabled: count > 0; model: library.selection.lines; currentIndex: library.selection.lineIndex
                                        onActivated: index => library.selectLine(index)
                                    }
                                    Picker {
                                        objectName: "episodePicker"
                                        Layout.fillWidth: true; Layout.minimumWidth: 75
                                        Accessible.name: "剧集"; placeholder: "剧集"
                                        enabled: count > 0; model: library.selection.episodes; currentIndex: library.selection.episodeIndex
                                        onActivated: index => library.selectEpisode(index)
                                    }
                                    MotionButton {
                                        objectName: "playSelectionButton"
                                        text: "播放正片"; iconName: "play"; appearance: "primary"
                                        enabled: library.selection.episodeIndex >= 0
                                        onClicked: library.playSelection()
                                    }
                                    MotionButton {
                                        objectName: "openSourcePageButton"
                                        text: "来源网页"; iconName: "link"; appearance: "quiet"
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
        anchors.bottomMargin: window.toastText ? 29 : 16
        width: Math.min(window.width - 40, toastLabel.implicitWidth + 28)
        height: toastLabel.implicitHeight + 22
        color: Theme.elevated; border.color: Theme.line; radius: 12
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
