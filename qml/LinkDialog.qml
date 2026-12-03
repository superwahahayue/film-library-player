import QtQuick
import QtQuick.Controls.Basic
import QtQuick.Layouts

Popup {
    id: popup
    objectName: "linkDialog"
    property string errorText: ""
    width: Math.min(455, parent.width - 40)
    x: Math.round((parent.width - width) / 2)
    y: Math.round((parent.height - height) / 2)
    padding: 21
    modal: true
    focus: true
    onOpened: linkField.forceActiveFocus()
    onClosed: errorText = ""
    enter: Transition {
        ParallelAnimation {
            NumberAnimation { property: "opacity"; from: 0; to: 1; duration: 180 }
            NumberAnimation { property: "scale"; from: .95; to: 1; duration: Theme.reveal; easing.type: Easing.OutCubic }
        }
    }
    exit: Transition { NumberAnimation { property: "opacity"; from: 1; to: 0; duration: Theme.quick } }
    background: Rectangle { color: Theme.panel; radius: 21; border.color: Theme.line }

    function submit() {
        if (library.openLink(linkField.text)) {
            linkField.clear()
            close()
        } else {
            errorText = "请输入完整的 HTTP 或 HTTPS 视频地址。"
        }
    }

    contentItem: ColumnLayout {
        spacing: 12
        RowLayout {
            Layout.fillWidth: true
            Text { text: "播放视频链接"; color: Theme.text; font.family: Theme.family; font.pixelSize: 21; font.weight: Font.DemiBold }
            Item { Layout.fillWidth: true }
            MotionButton { iconName: "close"; hint: "关闭"; appearance: "quiet"; onClicked: popup.close() }
        }
        TextField {
            id: linkField
            objectName: "linkField"
            Layout.fillWidth: true
            Layout.preferredHeight: 43
            leftPadding: 11
            rightPadding: 11
            color: Theme.text; font.family: Theme.family; font.pixelSize: 13
            selectionColor: Theme.selected; selectedTextColor: Theme.text
            placeholderText: "粘贴视频直链或 HLS 清单地址"
            placeholderTextColor: Theme.subdued
            selectByMouse: true
            onAccepted: popup.submit()
            onTextChanged: popup.errorText = ""
            background: Rectangle {
                color: Theme.canvas; radius: 10
                border.color: linkField.activeFocus ? Theme.accent : Theme.line
                Behavior on border.color { ColorAnimation { duration: Theme.quick } }
            }
        }
        Text {
            Layout.fillWidth: true
            visible: text.length > 0; text: popup.errorText
            color: Theme.danger; font.family: Theme.family; font.pixelSize: 12; wrapMode: Text.Wrap
        }
        MotionButton { Layout.alignment: Qt.AlignRight; text: "播放"; iconName: "play"; appearance: "primary"; onClicked: popup.submit() }
    }
}
