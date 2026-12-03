import QtQuick
import QtQuick.Controls.Basic
import QtQuick.Layouts

Popup {
    id: popup
    objectName: "linkDialog"
    property string errorText: ""
    width: Math.min(460, parent.width - 40)
    x: Math.round((parent.width - width) / 2)
    y: Math.round((parent.height - height) / 2)
    padding: 24
    modal: true
    focus: true
    onOpened: linkField.forceActiveFocus()
    onClosed: errorText = ""
    enter: Transition {
        ParallelAnimation {
            NumberAnimation { property: "opacity"; from: 0; to: 1; duration: 180 }
            NumberAnimation { property: "scale"; from: .96; to: 1; duration: Theme.reveal; easing.type: Easing.OutCubic }
        }
    }
    exit: Transition { NumberAnimation { property: "opacity"; from: 1; to: 0; duration: Theme.quick } }
    background: Rectangle { color: Theme.panel; radius: Theme.radiusLg; border.color: Theme.lineStrong }

    function submit() {
        if (library.openLink(linkField.text)) {
            linkField.clear()
            close()
        } else {
            errorText = "请输入完整的 HTTP 或 HTTPS 视频地址。"
        }
    }

    contentItem: ColumnLayout {
        spacing: 16
        RowLayout {
            Layout.fillWidth: true
            spacing: 12
            Rectangle {
                Layout.preferredWidth: 38; Layout.preferredHeight: 38; radius: 19
                color: Theme.accentSoft
                Glyph { anchors.centerIn: parent; name: "link"; ink: Theme.accent }
            }
            ColumnLayout {
                spacing: 1
                Text { text: "播放视频链接"; color: Theme.text; font.family: Theme.family; font.pixelSize: 18; font.weight: Font.DemiBold }
                Text { text: "支持 HTTP / HTTPS 直链及 HLS 清单"; color: Theme.subdued; font.family: Theme.family; font.pixelSize: 11 }
            }
            Item { Layout.fillWidth: true }
            MotionButton { touch: 34; iconName: "close"; hint: "关闭"; appearance: "quiet"; onClicked: popup.close() }
        }
        TextField {
            id: linkField
            objectName: "linkField"
            Layout.fillWidth: true
            Layout.preferredHeight: 42
            leftPadding: 16
            rightPadding: 16
            color: Theme.text; font.family: Theme.family; font.pixelSize: 13
            selectionColor: Theme.selected; selectedTextColor: Theme.text
            placeholderText: "粘贴视频直链或 .m3u8 地址"
            placeholderTextColor: Theme.subdued
            selectByMouse: true
            onAccepted: popup.submit()
            onTextChanged: popup.errorText = ""
            background: Rectangle {
                color: Theme.canvas; radius: height / 2
                border.width: linkField.activeFocus ? 1 : 0
                border.color: Theme.lineAccent
                Behavior on border.color { ColorAnimation { duration: Theme.quick } }
            }
        }
        Text {
            Layout.fillWidth: true
            visible: text.length > 0; text: popup.errorText
            color: Theme.danger; font.family: Theme.family; font.pixelSize: 12; wrapMode: Text.Wrap
        }
        RowLayout {
            Layout.fillWidth: true
            spacing: 8
            Item { Layout.fillWidth: true }
            MotionButton { text: "取消"; appearance: "quiet"; onClicked: popup.close() }
            MotionButton { text: "开始播放"; iconName: "play"; appearance: "primary"; onClicked: popup.submit() }
        }
    }
}
