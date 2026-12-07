import QtQuick
import QtQuick.Controls.Basic
import QtQuick.Layouts

Popup {
    id: popup
    objectName: "dlnaDialog"

    width: Math.min(480, parent.width - 40)
    x: Math.round((parent.width - width) / 2)
    y: Math.round((parent.height - height) / 2)
    padding: 24
    modal: true
    focus: true
    onOpened: library.discoverDlnaDevices()
    enter: Transition {
        ParallelAnimation {
            NumberAnimation { property: "opacity"; from: 0; to: 1; duration: Theme.quick }
            NumberAnimation { property: "scale"; from: .96; to: 1; duration: Theme.reveal; easing.type: Easing.OutCubic }
        }
    }
    exit: Transition { NumberAnimation { property: "opacity"; from: 1; to: 0; duration: Theme.quick } }
    background: Rectangle { color: Theme.panel; radius: Theme.radiusLg; border.color: Theme.lineStrong }

    contentItem: ColumnLayout {
        spacing: 14

        RowLayout {
            Layout.fillWidth: true
            spacing: 12
            Rectangle {
                Layout.preferredWidth: 38; Layout.preferredHeight: 38; radius: 19
                color: Theme.accentSoft
                Glyph { anchors.centerIn: parent; name: "cast"; ink: Theme.accent }
            }
            ColumnLayout {
                spacing: 2
                Text { text: "DLNA 投屏与直链"; color: Theme.text; font.family: Theme.family; font.pixelSize: 18; font.weight: Font.DemiBold }
                Text { text: "将当前视频流推送到同一 Wi-Fi 下的电视/盒子播放"; color: Theme.subdued; font.family: Theme.family; font.pixelSize: 11 }
            }
            Item { Layout.fillWidth: true }
            MotionButton { touch: 34; iconName: "close"; hint: "关闭"; appearance: "quiet"; onClicked: popup.close() }
        }

        Rectangle {
            Layout.fillWidth: true
            implicitHeight: statusRow.implicitHeight + 18
            radius: Theme.radiusSm
            color: Theme.canvas
            border.color: Theme.line
            RowLayout {
                id: statusRow
                anchors.fill: parent
                anchors.margins: 9
                spacing: 8
                SpinRing { Layout.preferredWidth: 15; Layout.preferredHeight: 15; stroke: 1.8; running: !!library.dlnaState.busy }
                Text {
                    Layout.fillWidth: true
                    text: library.dlnaState.feedback || "准备扫描局域网设备…"
                    color: Theme.muted; font.family: Theme.family; font.pixelSize: 12; wrapMode: Text.Wrap
                }
                MotionButton {
                    touch: 28; text: "重新扫描"; appearance: "quiet"
                    enabled: !library.dlnaState.busy
                    onClicked: library.discoverDlnaDevices()
                }
            }
        }

        ListView {
            id: deviceList
            Layout.fillWidth: true
            Layout.preferredHeight: Math.min(220, Math.max(96, contentHeight))
            clip: true
            spacing: 8
            model: library.dlnaState.devices || []
            ScrollBar.vertical: SlimScrollBar {}
            delegate: Rectangle {
                required property var modelData
                width: deviceList.width - 6
                height: 54
                radius: Theme.radiusMd
                color: Theme.canvas
                border.color: Theme.line
                RowLayout {
                    anchors.fill: parent
                    anchors.leftMargin: 14
                    anchors.rightMargin: 12
                    spacing: 10
                    ColumnLayout {
                        Layout.fillWidth: true
                        spacing: 2
                        Text {
                            Layout.fillWidth: true
                            text: modelData.name
                            color: Theme.text; font.family: Theme.family; font.pixelSize: 13; font.weight: Font.Medium
                            elide: Text.ElideRight
                        }
                        Text {
                            Layout.fillWidth: true
                            text: modelData.location
                            color: Theme.subdued; font.family: Theme.monoFamily; font.pixelSize: 10
                            elide: Text.ElideMiddle
                        }
                    }
                    MotionButton {
                        touch: 30; text: "投屏播放"; iconName: "cast"; appearance: "primary"
                        enabled: !library.dlnaState.busy
                        onClicked: library.castCurrentToDlna(modelData.controlUrl)
                    }
                }
            }

            ColumnLayout {
                anchors.centerIn: parent
                width: parent.width - 24
                visible: deviceList.count === 0 && !library.dlnaState.busy
                spacing: 4
                Text {
                    Layout.fillWidth: true
                    horizontalAlignment: Text.AlignHCenter
                    text: "暂未发现 DLNA 投屏设备"
                    color: Theme.muted; font.family: Theme.family; font.pixelSize: 13; font.weight: Font.Medium
                }
                Text {
                    Layout.fillWidth: true
                    horizontalAlignment: Text.AlignHCenter
                    text: "也可点击下方「复制视频流直链」，粘贴到 VLC / MPV / PotPlayer 播放"
                    color: Theme.subdued; font.family: Theme.family; font.pixelSize: 11; wrapMode: Text.Wrap
                }
            }
        }

        RowLayout {
            Layout.fillWidth: true
            spacing: 8
            MotionButton {
                touch: 34; text: "复制视频流直链"; iconName: "link"; appearance: "quiet"
                onClicked: library.copyCurrentStreamUrl()
            }
            Item { Layout.fillWidth: true }
            MotionButton { touch: 34; text: "关闭"; onClicked: popup.close() }
        }
    }
}
