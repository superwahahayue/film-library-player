import QtQuick
import QtQuick.Controls.Basic

ComboBox {
    id: control
    property string placeholder: "请选择"
    property int cornerRadius: -1
    hoverEnabled: true
    implicitHeight: 36
    implicitWidth: 120
    leftPadding: 13
    rightPadding: 30
    HoverHandler { enabled: control.enabled; cursorShape: Qt.PointingHandCursor }
    background: Rectangle {
        radius: control.cornerRadius >= 0 ? control.cornerRadius : control.height / 2
        color: control.hovered || control.popup.visible ? Theme.hovered : Theme.elevated
        border.width: control.visualFocus || control.popup.visible ? 1 : 0
        border.color: Theme.lineAccent
        Behavior on color { ColorAnimation { duration: Theme.quick } }
        Behavior on border.color { ColorAnimation { duration: Theme.quick } }
    }
    indicator: Glyph {
        name: "chevron"
        width: 15; height: 15
        ink: control.popup.visible ? Theme.accent : Theme.muted
        x: control.width - width - 10
        y: (control.height - height) / 2
        rotation: control.popup.visible ? 180 : 0
        Behavior on rotation { NumberAnimation { duration: Theme.quick } }
    }
    contentItem: Text {
        text: control.currentIndex >= 0 ? control.displayText : control.placeholder
        color: control.enabled ? Theme.text : Theme.subdued
        verticalAlignment: Text.AlignVCenter
        font.family: Theme.family
        font.pixelSize: 13
        elide: Text.ElideRight
    }
    delegate: ItemDelegate {
        required property var modelData
        required property int index
        readonly property bool isCurrent: control.currentIndex === index
        width: ListView.view.width
        implicitHeight: 34
        leftPadding: 11
        rightPadding: 11
        highlighted: control.highlightedIndex === index
        HoverHandler { cursorShape: Qt.PointingHandCursor }
        contentItem: Row {
            spacing: 8
            Text {
                width: parent.width - (isCurrent ? 22 : 0)
                anchors.verticalCenter: parent.verticalCenter
                text: modelData
                color: isCurrent ? Theme.accent : Theme.text
                font.family: Theme.family
                font.pixelSize: 13
                font.weight: isCurrent ? Font.Medium : Font.Normal
                elide: Text.ElideRight
            }
            Glyph {
                visible: isCurrent
                anchors.verticalCenter: parent.verticalCenter
                name: "check"
                width: 14; height: 14
                ink: Theme.accent
            }
        }
        background: Rectangle {
            radius: Theme.radiusSm
            color: parent.highlighted ? Theme.selected : "transparent"
            Behavior on color { ColorAnimation { duration: Theme.quick } }
        }
    }
    popup: Popup {
        y: control.height + 6
        width: control.width
        implicitHeight: Math.min(contentItem.implicitHeight + 12, 245)
        padding: 6
        enter: Transition { NumberAnimation { property: "opacity"; from: 0; to: 1; duration: Theme.quick } }
        exit: Transition { NumberAnimation { property: "opacity"; from: 1; to: 0; duration: 85 } }
        background: Rectangle { radius: Theme.radiusMd; color: Theme.panel; border.color: Theme.lineStrong }
        contentItem: ListView {
            clip: true
            implicitHeight: contentHeight
            model: control.popup.visible ? control.delegateModel : null
            currentIndex: control.highlightedIndex
            ScrollBar.vertical: SlimScrollBar {}
        }
    }
}
