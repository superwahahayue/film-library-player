import QtQuick
import QtQuick.Controls.Basic

Button {
    id: control
    property string iconName: ""
    property string hint: ""
    property string appearance: "secondary"
    property int touch: 38
    property int cornerRadius: -1
    property bool activeDot: false
    readonly property bool primary: appearance === "primary"
    readonly property bool quiet: appearance === "quiet" || appearance === "close"
    readonly property color ink: enabled
                                 ? (primary ? Theme.accentInk : activeDot ? Theme.accent : Theme.text)
                                 : Theme.subdued
    hoverEnabled: true
    focusPolicy: Qt.StrongFocus
    padding: 0
    implicitHeight: touch
    implicitWidth: text.length ? Math.max(touch, buttonContent.implicitWidth + 28) : touch
    scale: down && cornerRadius !== 0 ? .97 : 1
    Accessible.name: text || hint
    Behavior on scale { NumberAnimation { duration: Theme.quick; easing.type: Easing.OutCubic } }

    HoverHandler { enabled: control.enabled; cursorShape: Qt.PointingHandCursor }

    background: Rectangle {
        radius: control.cornerRadius >= 0 ? control.cornerRadius : control.height / 2
        color: !control.enabled ? "#1a1d25"
              : control.primary ? (control.hovered ? Theme.accentHover : Theme.accent)
              : control.appearance === "close" && control.hovered ? "#c42b1c"
              : control.hovered || control.down ? Theme.hovered
              : control.activeDot ? Theme.accentSoft
              : control.quiet ? "transparent" : Theme.elevated
        border.width: control.visualFocus || control.activeDot ? 1 : 0
        border.color: control.visualFocus ? Theme.accent : Theme.lineAccent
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
        Rectangle {
            visible: control.activeDot
            width: 5
            height: 5
            radius: 2.5
            color: Theme.accent
            anchors.top: parent.top
            anchors.right: parent.right
            anchors.topMargin: 5
            anchors.rightMargin: 5
        }
    }
    ToolTip {
        visible: control.hovered && control.hint.length > 0
        text: control.hint
        delay: 500
        padding: 8
        contentItem: Text {
            text: control.hint
            color: Theme.text
            font.family: Theme.family
            font.pixelSize: 11
        }
        background: Rectangle {
            color: Theme.panel
            radius: Theme.radiusSm
            border.color: Theme.lineStrong
        }
    }
}
