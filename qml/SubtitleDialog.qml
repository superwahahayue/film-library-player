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
    width: Math.min(460, parent.width - 40)
    x: Math.round((parent.width - width) / 2)
    y: Math.round((parent.height - height) / 2)
    padding: 24
    modal: true
    focus: true
    onOpened: {
        device.currentIndex = Math.max(0, devices.indexOf(library.subtitles.mode))
        language.currentIndex = Math.max(0, languages.indexOf(library.subtitles.language))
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
            }
        }
        Rectangle {
            id: statusBox
            readonly property string message: library.subtitles.status
                  ? (library.subtitles.device ? library.subtitles.device + " · " : "") + library.subtitles.status
                  : library.subtitles.modelsReady ? "" : "首次生成需下载约 985 MB 的模型，音频全程在本机处理。"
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
