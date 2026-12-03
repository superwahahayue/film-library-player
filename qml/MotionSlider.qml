import QtQuick
import QtQuick.Controls.Basic

Slider {
    id: control
    hoverEnabled: true
    implicitHeight: 23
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
        color: Theme.line
        Behavior on height { NumberAnimation { duration: Theme.quick } }
        Rectangle {
            width: Math.max(0, parent.width * control.visualPosition)
            height: parent.height
            radius: height / 2
            color: control.enabled ? Theme.accent : Theme.line
        }
    }
    handle: Rectangle {
        width: 11
        height: 11
        radius: width / 2
        x: control.leftPadding + control.visualPosition * control.availableWidth - width / 2
        y: (control.height - height) / 2
        color: Theme.accent
        border.width: control.visualFocus ? 1 : 0
        border.color: Theme.text
        scale: control.pressed ? 1.26 : 1
        opacity: !control.enabled ? 0 : control.hovered || control.pressed || control.visualFocus ? 1 : .78
        Behavior on opacity { NumberAnimation { duration: Theme.quick } }
        Behavior on scale { NumberAnimation { duration: Theme.quick; easing.type: Easing.OutCubic } }
    }
}
