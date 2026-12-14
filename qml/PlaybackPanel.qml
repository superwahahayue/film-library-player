import QtQuick
import QtQuick.Controls.Basic
import QtQuick.Layouts

Popup {
    id: panel
    objectName: "playbackPanel"
    width: Math.min(360, parent.width - 32)
    x: Math.max(8, (parent.width - width) / 2)
    y: Math.max(8, (parent.height - height) / 2)
    padding: 20
    focus: true
    modal: true
    closePolicy: Popup.CloseOnEscape | Popup.CloseOnPressOutside
    enter: Transition {
        ParallelAnimation {
            NumberAnimation { property: "opacity"; from: 0; to: 1; duration: Theme.quick }
            NumberAnimation { property: "scale"; from: .96; to: 1; duration: Theme.reveal; easing.type: Easing.OutCubic }
        }
    }
    exit: Transition { NumberAnimation { property: "opacity"; to: 0; duration: Theme.quick } }
    background: Rectangle { color: Theme.panel; radius: Theme.radiusLg; border.color: Theme.lineStrong }
    contentItem: ColumnLayout {
        spacing: 12
        RowLayout {
            Layout.fillWidth: true
            Text { text: "播放信息  ·  " + library.media.engine; color: Theme.text; font.family: Theme.family; font.pixelSize: 17; font.bold: true }
            Item { Layout.fillWidth: true }
            MotionButton { iconName: "close"; appearance: "quiet"; touch: 28; onClicked: panel.close() }
        }
        GridLayout {
            columns: 2; rowSpacing: 8; columnSpacing: 10; Layout.fillWidth: true
            Repeater {
                model: [
                    ["视频解码", library.media.hwaccel ? (library.media.decoder || "GPU") : "CPU"],
                    ["视频分辨率", library.media.resolution || "—"],
                    ["显示帧率", library.metrics.fps + " FPS"],
                    [library.metrics.local ? "读取速度" : "媒体接收速度", library.metrics.speed],
                    ["已缓冲", library.metrics.buffer + " 秒"],
                    ["重连次数", String(library.metrics.retries)],
                    ["播放速度", library.media.rate + "×"],
                    ["音轨", library.media.audioIndex >= 0 ? (library.media.audioIndex + 1) + " / " + library.media.audioTracks.length : "—"]
                ]
                delegate: Rectangle {
                    required property var modelData
                    Layout.fillWidth: true; Layout.preferredHeight: 54
                    radius: Theme.radiusSm; color: Theme.elevated
                    Column {
                        anchors.left: parent.left; anchors.leftMargin: 12; anchors.verticalCenter: parent.verticalCenter
                        spacing: 3
                        Text { text: modelData[0]; color: Theme.muted; font.family: Theme.family; font.pixelSize: 11 }
                        Text { text: modelData[1]; color: Theme.text; font.family: Theme.monoFamily; font.pixelSize: 13 }
                    }
                }
            }
        }
        RowLayout {
            Text { text: "自动跳过片头片尾"; color: Theme.text; font.family: Theme.family; font.pixelSize: 14 }
            Item { Layout.fillWidth: true }
            MotionButton {
                text: library.media.autoSkip ? "已开启" : "已关闭"
                appearance: library.media.autoSkip ? "primary" : "quiet"
                touch: 30
                onClicked: library.configureSkip(!library.media.autoSkip, library.media.intro, library.media.outro)
            }
        }
        Repeater {
            model: ["片头", "片尾"]
            delegate: RowLayout {
                required property string modelData
                required property int index
                readonly property int seconds: index === 0 ? library.media.intro : library.media.outro
                function change(delta) {
                    library.configureSkip(library.media.autoSkip, library.media.intro + (index === 0 ? delta : 0),
                                          library.media.outro + (index === 1 ? delta : 0))
                }
                Layout.fillWidth: true
                Text { text: modelData; color: Theme.muted; font.family: Theme.family }
                Item { Layout.fillWidth: true }
                MotionButton { text: "− 5"; touch: 28; enabled: seconds > 0; onClicked: change(-5) }
                Text { text: seconds + " 秒"; color: Theme.accent; Layout.preferredWidth: 64; horizontalAlignment: Text.AlignHCenter }
                MotionButton { text: "+ 5"; touch: 28; enabled: seconds < 300; onClicked: change(5) }
            }
        }
        Text {
            text: "仅用于 10 分钟以上的多集视频，设为 0 秒可单独关闭。"
            color: Theme.muted; font.family: Theme.family; font.pixelSize: 11
            wrapMode: Text.Wrap; Layout.fillWidth: true
        }
    }
}
