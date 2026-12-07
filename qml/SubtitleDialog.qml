import QtQuick
import QtQuick.Controls.Basic
import QtQuick.Dialogs
import QtQuick.Layouts

Popup {
    id: popup
    objectName: "subtitleDialog"
    readonly property var devices: ["auto", "cpu", "cuda"]
    readonly property var languages: ["", "ja", "en", "ko", "zh"]

    FileDialog {
        id: loadSubtitleDialog
        title: "加载外挂字幕"
        nameFilters: ["字幕文件 (*.srt *.vtt)", "所有文件 (*)"]
        onAccepted: { library.loadSubtitleFile(selectedFile); popup.close() }
    }
    FileDialog {
        id: exportSubtitleDialog
        title: "导出 SRT 字幕"
        fileMode: FileDialog.SaveFile
        defaultSuffix: "srt"
        nameFilters: ["SRT 字幕 (*.srt)"]
        onAccepted: library.exportSubtitles(selectedFile)
    }
    FolderDialog {
        id: modelsFolderDialog
        title: "选择字幕模型存放目录"
        currentFolder: library.subtitles.modelsDirUrl
        onAccepted: {
            library.setSubtitleModelsDir(selectedFolder.toString())
            modelsDirField.text = library.subtitles.modelsDir
        }
    }
    Connections {
        target: library
        function onSubtitlesChanged() {
            if (!modelsDirField.activeFocus)
                modelsDirField.text = library.subtitles.modelsDir
        }
    }
    width: Math.min(520, parent.width - 40)
    x: Math.round((parent.width - width) / 2)
    y: Math.round((parent.height - height) / 2)
    padding: 24
    modal: true
    focus: true
    onOpened: {
        device.currentIndex = Math.max(0, devices.indexOf(library.subtitles.mode))
        language.currentIndex = Math.max(0, languages.indexOf(library.subtitles.language))
        modelsDirField.text = library.subtitles.modelsDir
    }
    enter: Transition {
        ParallelAnimation {
            NumberAnimation { property: "opacity"; from: 0; to: 1; duration: Theme.quick }
            NumberAnimation { property: "scale"; from: .96; to: 1; duration: Theme.reveal; easing.type: Easing.OutCubic }
        }
    }
    exit: Transition { NumberAnimation { property: "opacity"; from: 1; to: 0; duration: Theme.quick } }
    background: Rectangle { color: Theme.panel; radius: Theme.radiusLg; border.color: Theme.lineStrong }

    contentItem: ColumnLayout {
        spacing: 16
        RowLayout {
            Layout.fillWidth: true
            spacing: 12
            Rectangle {
                Layout.preferredWidth: 38; Layout.preferredHeight: 38; radius: 19
                color: Theme.accentSoft
                Glyph { anchors.centerIn: parent; name: "captions"; ink: Theme.accent }
            }
            ColumnLayout {
                spacing: 1
                Text { text: "本地中文字幕"; color: Theme.text; font.family: Theme.family; font.pixelSize: 18; font.weight: Font.DemiBold }
                Text { text: "离线语音识别与中文字幕翻译"; color: Theme.subdued; font.family: Theme.family; font.pixelSize: 11 }
            }
            Item { Layout.fillWidth: true }
            MotionButton { touch: 34; iconName: "close"; hint: "关闭字幕设置"; appearance: "quiet"; onClicked: popup.close() }
        }
        Rectangle {
            Layout.fillWidth: true
            Layout.preferredHeight: formColumn.implicitHeight + 28
            radius: Theme.radiusMd
            color: Theme.canvas
            ColumnLayout {
                id: formColumn
                anchors.fill: parent
                anchors.margins: 14
                spacing: 12
                RowLayout {
                    Layout.fillWidth: true
                    Text { text: "音轨语言"; color: Theme.muted; font.family: Theme.family; font.pixelSize: 13; Layout.preferredWidth: 70 }
                    Picker {
                        id: language
                        objectName: "subtitleLanguage"
                        Layout.fillWidth: true
                        Accessible.name: "音轨语言"
                        model: ["自动识别", "日语", "英语", "韩语", "中文"]
                    }
                }
                RowLayout {
                    Layout.fillWidth: true
                    Text { text: "推理设备"; color: Theme.muted; font.family: Theme.family; font.pixelSize: 13; Layout.preferredWidth: 70 }
                    Picker {
                        id: device
                        objectName: "subtitleDevice"
                        Layout.fillWidth: true
                        Accessible.name: "字幕推理设备"
                        model: ["自动（优先 CUDA）", "CPU", "CUDA（NVIDIA）"]
                    }
                }
                RowLayout {
                    Layout.fillWidth: true
                    visible: (library.media.audioTracks || []).length > 1
                    Text { text: "音轨切换"; color: Theme.muted; font.family: Theme.family; font.pixelSize: 13; Layout.preferredWidth: 70 }
                    Picker {
                        id: audioTrackPicker
                        objectName: "audioTrackPicker"
                        Layout.fillWidth: true
                        Accessible.name: "音轨切换"
                        model: library.media.audioTracks || []
                        currentIndex: Math.max(0, library.media.audioIndex || 0)
                        onActivated: index => library.selectAudioTrack(index)
                    }
                }
                RowLayout {
                    Layout.fillWidth: true
                    spacing: 6
                    Text { text: "时间校准"; color: Theme.muted; font.family: Theme.family; font.pixelSize: 13; Layout.preferredWidth: 70 }
                    MotionButton { touch: 30; text: "-0.5s"; appearance: "quiet"; hint: "字幕提前 0.5 秒 ([)"; onClicked: library.adjustSubtitleOffset(-0.5) }
                    Rectangle {
                        Layout.preferredHeight: 30
                        Layout.preferredWidth: 72
                        radius: Theme.radiusXs
                        color: Theme.panel
                        border.color: Theme.line
                        Text {
                            anchors.centerIn: parent
                            text: ((library.subtitles.offset || 0) >= 0 ? "+" : "") + Number(library.subtitles.offset || 0).toFixed(1) + "s"
                            color: Math.abs(library.subtitles.offset || 0) > 0.01 ? Theme.accent : Theme.muted
                            font.family: Theme.monoFamily; font.pixelSize: 12; font.weight: Font.Medium
                        }
                    }
                    MotionButton { touch: 30; text: "+0.5s"; appearance: "quiet"; hint: "字幕延后 0.5 秒 (])"; onClicked: library.adjustSubtitleOffset(0.5) }
                    MotionButton {
                        visible: Math.abs(library.subtitles.offset || 0) > 0.01
                        touch: 30; text: "归零"; appearance: "quiet"
                        onClicked: library.resetSubtitleOffset()
                    }
                    Item { Layout.fillWidth: true }
                }
                RowLayout {
                    Layout.fillWidth: true
                    spacing: 6
                    Text { text: "字幕字号"; color: Theme.muted; font.family: Theme.family; font.pixelSize: 13; Layout.preferredWidth: 70 }
                    Repeater {
                        model: [
                            { label: "小", scale: 0.85 },
                            { label: "标准", scale: 1.0 },
                            { label: "大", scale: 1.2 },
                            { label: "特大", scale: 1.4 }
                        ]
                        delegate: MotionButton {
                            required property var modelData
                            touch: 30
                            text: modelData.label
                            appearance: Math.abs((library.subtitles.fontScale || 1.0) - modelData.scale) < 0.05 ? "primary" : "quiet"
                            onClicked: library.setSubtitleScale(modelData.scale)
                        }
                    }
                    Item { Layout.fillWidth: true }
                }
                RowLayout {
                    Layout.fillWidth: true
                    spacing: 6
                    Text { text: "模型位置"; color: Theme.muted; font.family: Theme.family; font.pixelSize: 13; Layout.preferredWidth: 70 }
                    TextField {
                        id: modelsDirField
                        objectName: "subtitleModelsDir"
                        Layout.fillWidth: true
                        Layout.preferredHeight: 34
                        leftPadding: 12
                        rightPadding: 12
                        enabled: !library.subtitles.busy && !library.subtitles.modelsLockedByEnv
                        text: library.subtitles.modelsDir
                        color: Theme.text; font.family: Theme.family; font.pixelSize: 12
                        selectionColor: Theme.selected; selectedTextColor: Theme.text
                        placeholderText: "选择或输入模型文件夹路径"
                        placeholderTextColor: Theme.subdued
                        selectByMouse: true
                        onAccepted: {
                            if (text.trim() !== library.subtitles.modelsDir)
                                library.setSubtitleModelsDir(text)
                            text = library.subtitles.modelsDir
                        }
                        background: Rectangle {
                            color: Theme.panel; radius: Theme.radiusSm
                            border.width: 1
                            border.color: modelsDirField.activeFocus ? Theme.lineAccent : Theme.line
                            Behavior on border.color { ColorAnimation { duration: Theme.quick } }
                        }
                    }
                    MotionButton {
                        objectName: "browseModelsDirButton"
                        touch: 34
                        text: "更改"
                        appearance: "quiet"
                        hint: "选择模型存放文件夹"
                        enabled: !library.subtitles.busy && !library.subtitles.modelsLockedByEnv
                        onClicked: modelsFolderDialog.open()
                    }
                    MotionButton {
                        objectName: "openModelsDirButton"
                        touch: 34
                        text: "打开"
                        appearance: "quiet"
                        hint: "在资源管理器中打开当前模型目录"
                        onClicked: library.openSubtitleModelsDir()
                    }
                    MotionButton {
                        objectName: "resetModelsDirButton"
                        visible: library.subtitles.modelsCustom && !library.subtitles.modelsLockedByEnv
                        touch: 34
                        text: "默认"
                        appearance: "quiet"
                        hint: "恢复默认模型目录"
                        enabled: !library.subtitles.busy
                        onClicked: library.resetSubtitleModelsDir()
                    }
                }
                RowLayout {
                    Layout.fillWidth: true
                    spacing: 6
                    Item { Layout.preferredWidth: 70 }
                    Rectangle {
                        Layout.preferredWidth: 6; Layout.preferredHeight: 6; radius: 3
                        Layout.alignment: Qt.AlignVCenter
                        color: library.subtitles.modelsReady ? Theme.ok : Theme.accent
                    }
                    Text {
                        Layout.fillWidth: true
                        text: library.subtitles.modelsLockedByEnv
                              ? "当前由环境变量 FILMLIBRARY_MODELS_DIR 指定"
                              : library.subtitles.modelsReady
                                ? "已检测到完整离线模型，可直接生成字幕"
                                : "首次生成自动下载约 985 MB（无代理自动走国内镜像）"
                        color: library.subtitles.modelsReady ? Theme.ok : Theme.subdued
                        font.family: Theme.family; font.pixelSize: 11; wrapMode: Text.Wrap
                    }
                }
            }
        }
        Rectangle {
            id: statusBox
            readonly property string message: library.subtitles.status
                  ? (library.subtitles.device ? library.subtitles.device + " · " : "") + library.subtitles.status
                  : ""
            readonly property bool ready: !library.subtitles.error && !library.subtitles.busy && library.subtitles.active && library.subtitles.status.length > 0
            Layout.fillWidth: true
            visible: message.length > 0
            implicitHeight: statusRow.implicitHeight + 16
            radius: Theme.radiusSm
            color: library.subtitles.error ? "#1eff9b8e" : ready ? Theme.okSoft : Theme.canvas
            RowLayout {
                id: statusRow
                anchors.fill: parent
                anchors.leftMargin: 12
                anchors.rightMargin: 12
                anchors.topMargin: 8
                anchors.bottomMargin: 8
                spacing: 8
                Rectangle {
                    Layout.preferredWidth: 6; Layout.preferredHeight: 6; radius: 3
                    Layout.alignment: Qt.AlignVCenter
                    color: library.subtitles.error ? Theme.danger : statusBox.ready ? Theme.ok : Theme.accent
                }
                Text {
                    Layout.fillWidth: true
                    text: statusBox.message
                    color: library.subtitles.error ? Theme.danger : statusBox.ready ? Theme.ok : Theme.muted
                    font.family: Theme.family; font.pixelSize: 12; lineHeight: 1.4; wrapMode: Text.Wrap; textFormat: Text.PlainText
                }
            }
        }
        RowLayout {
            Layout.fillWidth: true
            spacing: 6
            MotionButton {
                objectName: "loadSrtButton"
                touch: 34
                text: "外挂字幕"
                appearance: "quiet"
                hint: "加载本地 .srt 或 .vtt 字幕文件"
                enabled: ["playing", "paused"].includes(library.media.state)
                onClicked: loadSubtitleDialog.open()
            }
            MotionButton {
                objectName: "exportSrtButton"
                touch: 34
                text: "导出 SRT"
                appearance: "quiet"
                hint: "将当前已生成字幕导出为 .srt 文件"
                enabled: library.subtitles.canExport
                onClicked: exportSubtitleDialog.open()
            }
            Item { Layout.fillWidth: true }
            MotionButton {
                objectName: "disableSubtitlesButton"
                visible: library.subtitles.active
                touch: 34
                text: "关闭字幕"
                onClicked: { library.disableSubtitles(); popup.close() }
            }
            MotionButton {
                objectName: "enableSubtitlesButton"
                touch: 34
                text: library.subtitles.modelsReady ? "生成字幕" : "下载模型并生成"
                appearance: "primary"
                enabled: ["playing", "paused"].includes(library.media.state)
                onClicked: {
                    library.enableSubtitles(popup.devices[device.currentIndex], popup.languages[language.currentIndex])
                    popup.close()
                }
            }
        }
    }
}
