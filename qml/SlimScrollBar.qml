import QtQuick
import QtQuick.Controls.Basic

ScrollBar {
    id: control
    policy: ScrollBar.AsNeeded
    hoverEnabled: true
    implicitWidth: 8
    implicitHeight: 8
    padding: 1

    contentItem: Rectangle {
        implicitWidth: control.hovered || control.pressed ? 6 : 4
        implicitHeight: control.hovered || control.pressed ? 6 : 4
        radius: 3
        color: control.pressed ? "#70ffffff" : control.hovered ? "#48ffffff" : "#2affffff"
        opacity: control.size < 1.0 ? 1 : 0
        Behavior on color { ColorAnimation { duration: Theme.quick } }
        Behavior on implicitWidth { NumberAnimation { duration: Theme.quick } }
    }
    background: Item {}
}
