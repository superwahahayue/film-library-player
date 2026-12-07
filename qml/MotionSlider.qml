import QtQuick
import QtQuick.Controls.Basic

Slider {
    id: control
    property real bufferedRatio: 0
    hoverEnabled: true
    implicitHeight: 22
    leftPadding: 8
    rightPadding: 8
    focusPolicy: Qt.StrongFocus

    HoverHandler {
        enabled: control.enabled
        cursorShape: control.pressed ? Qt.ClosedHandCursor : Qt.OpenHandCursor
    }

    background: Rectangle {
        x: control.leftPadding
        y: (control.height - height) / 2
        width: control.availableWidth
        height: control.hovered || control.pressed ? 5 : 3
        radius: height / 2
        color: "#26ffffff"
        Behavior on height { NumberAnimation { duration: Theme.quick } }
        Rectangle {
            visible: control.bufferedRatio > 0
            width: Math.max(0, Math.min(parent.width, parent.width * control.bufferedRatio))
            height: parent.height
            radius: height / 2
            color: "#47ffffff"
            Behavior on width { NumberAnimation { duration: 180; easing.type: Easing.OutCubic } }
        }
        Rectangle {
            width: Math.max(0, parent.width * control.visualPosition)
            height: parent.height
            radius: height / 2
            color: control.enabled ? Theme.accent : "#30ffffff"
        }
    }
    handle: Item {
        width: 16
        height: 16
        x: control.leftPadding + control.visualPosition * control.availableWidth - width / 2
        y: (control.height - height) / 2
        opacity: !control.enabled ? 0 : control.hovered || control.pressed || control.visualFocus ? 1 : .82
        Behavior on opacity { NumberAnimation { duration: Theme.quick } }

        Rectangle {
            anchors.centerIn: parent
            width: control.pressed ? 16 : control.hovered ? 14 : 0
            height: width
            radius: width / 2
            color: Theme.accentSoft
            Behavior on width { NumberAnimation { duration: Theme.quick; easing.type: Easing.OutCubic } }
        }
        Rectangle {
            anchors.centerIn: parent
            width: 10
            height: 10
            radius: 5
            color: Theme.accent
            border.width: control.visualFocus ? 1.5 : 0
            border.color: Theme.text
            scale: control.pressed ? 1.2 : 1
            Behavior on scale { NumberAnimation { duration: Theme.quick; easing.type: Easing.OutCubic } }
        }
    }
}
