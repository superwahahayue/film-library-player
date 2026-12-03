import QtQuick
import QtQuick.Controls.Basic

ComboBox {
    id: control
    property string placeholder: "请选择"
    hoverEnabled: true
    implicitHeight: 38
    implicitWidth: 120
    leftPadding: 12
    rightPadding: 32
    HoverHandler { enabled: control.enabled; cursorShape: Qt.PointingHandCursor }
    background: Rectangle {
        radius: 10
        color: control.hovered || control.popup.visible ? Theme.hovered : Theme.elevated
        border.color: control.visualFocus ? Theme.accent : Theme.line
        Behavior on color { ColorAnimation { duration: Theme.quick } }
    }
    indicator: Glyph {
        name: "chevron"
        ink: Theme.muted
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
        width: ListView.view.width
        implicitHeight: 36
        highlighted: control.highlightedIndex === index
        HoverHandler { cursorShape: Qt.PointingHandCursor }
        contentItem: Text {
            text: modelData
            color: Theme.text
            font.family: Theme.family
            font.pixelSize: 13
            verticalAlignment: Text.AlignVCenter
            elide: Text.ElideRight
        }
        background: Rectangle {
            radius: 8
            color: parent.highlighted ? Theme.selected : "transparent"
            Behavior on color { ColorAnimation { duration: Theme.quick } }
        }
    }
    popup: Popup {
        y: control.height + 5
        width: control.width
        implicitHeight: Math.min(contentItem.implicitHeight + 10, 245)
        padding: 5
        enter: Transition { NumberAnimation { property: "opacity"; from: 0; to: 1; duration: Theme.quick } }
        exit: Transition { NumberAnimation { property: "opacity"; from: 1; to: 0; duration: 85 } }
        background: Rectangle { radius: 11; color: Theme.panel; border.color: Theme.line }
        contentItem: ListView {
            clip: true
            implicitHeight: contentHeight
            model: control.popup.visible ? control.delegateModel : null
            currentIndex: control.highlightedIndex
            ScrollBar.vertical: ScrollBar { policy: ScrollBar.AsNeeded }
        }
    }
}
