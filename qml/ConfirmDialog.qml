import QtQuick
import QtQuick.Controls.Basic
import QtQuick.Layouts

Popup {
    id: popup
    objectName: "confirmDialog"

    property string heading: "确认操作"
    property string message: ""
    property string confirmLabel: "确认"
    property bool dangerous: true
    property var pendingAction: null

    function ask(title, body, label, action, isDangerous) {
        heading = title || "确认操作"
        message = body || ""
        confirmLabel = label || "确认"
        pendingAction = action || null
        dangerous = isDangerous === undefined ? true : !!isDangerous
        open()
    }

    width: Math.min(400, parent ? parent.width - 48 : 400)
    x: parent ? Math.round((parent.width - width) / 2) : 0
    y: parent ? Math.round((parent.height - height) / 2) : 0
    padding: 22
    modal: true
    focus: true
    closePolicy: Popup.CloseOnEscape | Popup.CloseOnPressOutside
    enter: Transition {
        ParallelAnimation {
            NumberAnimation { property: "opacity"; from: 0; to: 1; duration: Theme.quick }
            NumberAnimation { property: "scale"; from: .95; to: 1; duration: Theme.reveal; easing.type: Easing.OutCubic }
        }
    }
    exit: Transition { NumberAnimation { property: "opacity"; from: 1; to: 0; duration: Theme.quick } }
    background: Rectangle {
        color: Theme.panel
        radius: Theme.radiusLg
        border.color: Theme.lineStrong
    }

    contentItem: ColumnLayout {
        spacing: 14

        Text {
            Layout.fillWidth: true
            text: popup.heading
            color: Theme.text
            font.family: Theme.family
            font.pixelSize: 16
            font.weight: Font.DemiBold
            wrapMode: Text.Wrap
        }

        Text {
            Layout.fillWidth: true
            visible: popup.message.length > 0
            text: popup.message
            textFormat: Text.PlainText
            color: Theme.muted
            font.family: Theme.family
            font.pixelSize: 13
            lineHeight: 1.45
            wrapMode: Text.Wrap
        }

        RowLayout {
            Layout.fillWidth: true
            Layout.topMargin: 4
            spacing: 8
            Item { Layout.fillWidth: true }
            MotionButton {
                touch: 34
                text: "取消"
                appearance: "quiet"
                onClicked: {
                    popup.pendingAction = null
                    popup.close()
                }
            }
            Rectangle {
                id: confirmBtn
                Layout.preferredHeight: 34
                Layout.preferredWidth: Math.max(76, confirmBtnLabel.implicitWidth + 28)
                radius: Theme.radiusSm
                color: confirmMouse.containsMouse
                       ? (popup.dangerous ? "#ffafa4" : Theme.accentHover)
                       : (popup.dangerous ? Theme.danger : Theme.accent)
                Behavior on color { ColorAnimation { duration: Theme.quick } }
                Text {
                    id: confirmBtnLabel
                    anchors.centerIn: parent
                    text: popup.confirmLabel
                    color: Theme.accentInk
                    font.family: Theme.family
                    font.pixelSize: 13
                    font.weight: Font.DemiBold
                }
                MouseArea {
                    id: confirmMouse
                    anchors.fill: parent
                    hoverEnabled: true
                    cursorShape: Qt.PointingHandCursor
                    onClicked: {
                        const fn = popup.pendingAction
                        popup.pendingAction = null
                        popup.close()
                        if (typeof fn === "function") fn()
                    }
                }
            }
        }
    }
}
