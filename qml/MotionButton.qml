import QtQuick
import QtQuick.Controls.Basic

Button {
    id: control
    property string iconName: ""
    property string hint: ""
    property string appearance: "secondary"
    property int touch: 40
    readonly property bool primary: appearance === "primary"
    readonly property bool quiet: appearance === "quiet" || appearance === "close"
    readonly property color ink: enabled ? (primary ? Theme.accentInk : Theme.text) : Theme.subdued
    hoverEnabled: true
    focusPolicy: Qt.StrongFocus
    padding: 0
    implicitHeight: touch
    implicitWidth: text.length ? Math.max(touch, buttonContent.implicitWidth + 24) : touch
    scale: down ? .96 : 1
    Accessible.name: text || hint
    Behavior on scale { NumberAnimation { duration: Theme.quick; easing.type: Easing.OutCubic } }

    HoverHandler { enabled: control.enabled; cursorShape: Qt.PointingHandCursor }

    background: Rectangle {
        radius: Math.min(12, control.height / 3)
        color: !control.enabled ? "#202229" : control.primary ? (control.hovered ? Theme.accentHover : Theme.accent)
              : control.appearance === "close" && control.hovered ? "#5a2b28"
              : control.hovered || control.down ? Theme.hovered : control.quiet ? "transparent" : Theme.elevated
        border.width: control.visualFocus || (!control.quiet && !control.primary) ? 1 : 0
        border.color: control.visualFocus ? Theme.accent : Theme.line
        Behavior on color { ColorAnimation { duration: Theme.quick } }
        Behavior on border.color { ColorAnimation { duration: Theme.quick } }
    }
    contentItem: Item {
        Row {
            id: buttonContent
            anchors.centerIn: parent
            spacing: 7
            Glyph {
                name: control.iconName
                visible: name.length > 0
                ink: control.ink
                anchors.verticalCenter: parent.verticalCenter
            }
            Text {
                visible: control.text.length > 0
                text: control.text
                color: control.ink
                font.family: Theme.family
                font.pixelSize: 13
                font.weight: control.primary ? Font.DemiBold : Font.Medium
                anchors.verticalCenter: parent.verticalCenter
            }
        }
    }
    ToolTip.visible: hovered && hint.length > 0
    ToolTip.text: hint
    ToolTip.delay: 550
}
