import QtQuick
import QtQuick.Controls.Basic
import QtQuick.Layouts

Popup {
    id: sheet
    objectName: "sourceSheet"
    readonly property var picks: selectedUrls.map(function(url) {
        return library.sources.find(function(source) { return source.url === url })
    }).filter(function(source) { return source !== undefined })
    property var selectedUrls: []
    property real slideOffset: 0
    width: Math.min(565, parent.width - 26)
    height: parent.height - 30
    x: parent.width - width - 15
    y: 15
    padding: 0
    modal: true
    focus: true
    closePolicy: Popup.CloseOnEscape | Popup.CloseOnPressOutside
    onClosed: selectedUrls = []

    function preserveScroll(action) {
        const scrollPosition = sourcesList.contentY
        action()
        Qt.callLater(function() {
            sourcesList.contentY = Math.max(0, Math.min(scrollPosition, sourcesList.contentHeight - sourcesList.height))
        })
    }

    function toggle(url) {
        if (selectedUrls.includes(url))
            selectedUrls = selectedUrls.filter(function(value) { return value !== url })
        else
            selectedUrls = selectedUrls.concat([url])
    }

    enter: Transition {
        ParallelAnimation {
            NumberAnimation { property: "opacity"; from: 0; to: 1; duration: Theme.reveal }
            NumberAnimation { target: sheet; property: "slideOffset"; from: 75; to: 0; duration: Theme.reveal; easing.type: Easing.OutCubic }
        }
    }
    exit: Transition {
        ParallelAnimation {
            NumberAnimation { property: "opacity"; from: 1; to: 0; duration: 150 }
            NumberAnimation { target: sheet; property: "slideOffset"; to: 65; duration: 170; easing.type: Easing.InCubic }
        }
    }
    background: Rectangle {
        radius: 22
        color: Theme.panel
        border.color: Theme.line
        transform: Translate { x: sheet.slideOffset }
    }
    contentItem: Item {
        transform: Translate { x: sheet.slideOffset }
        ColumnLayout {
            anchors.fill: parent
            anchors.margins: 21
            spacing: 12

            RowLayout {
                Layout.fillWidth: true
                spacing: 11
                Rectangle {
                    Layout.preferredWidth: 42; Layout.preferredHeight: 42; radius: 13
                    color: Theme.selected
                    Glyph { anchors.centerIn: parent; name: "layers"; ink: Theme.accent }
                }
                ColumnLayout {
                    spacing: 2
                    Text { text: "片源管理"; color: Theme.text; font.family: Theme.family; font.pixelSize: 23; font.weight: Font.DemiBold }
                    Text {
                        text: library.enabledCount + " 个已启用  /  " + library.sources.length + " 个片源"
                        color: Theme.muted; font.family: Theme.family; font.pixelSize: 12
                    }
                }
                Item { Layout.fillWidth: true }
                MotionButton { iconName: "close"; hint: "关闭片源管理"; appearance: "quiet"; onClicked: sheet.close() }
            }

            Rectangle {
                Layout.fillWidth: true
                Layout.fillHeight: true
                Layout.minimumHeight: 100
                color: Theme.canvas
                border.color: Theme.line
                radius: 13
                ListView {
                    id: sourcesList
                    objectName: "sourceList"
                    anchors.fill: parent
                    anchors.margins: 5
                    spacing: 2
                    clip: true
                    model: library.sources
                    ScrollBar.vertical: ScrollBar { policy: ScrollBar.AsNeeded }
                    delegate: ItemDelegate {
                        id: sourceRow
                        required property var modelData
                        readonly property bool selected: sheet.selectedUrls.includes(modelData.url)
                        width: ListView.view.width - 5
                        implicitHeight: 52
                        leftPadding: 8; rightPadding: 9
                        hoverEnabled: true
                        Accessible.name: modelData.name + (modelData.enabled ? "，已启用" : "，已停用")
                        HoverHandler { cursorShape: Qt.PointingHandCursor }
                        onClicked: sheet.toggle(modelData.url)
                        background: Rectangle {
                            radius: 9
                            color: sourceRow.selected ? Theme.selected : sourceRow.hovered ? Theme.elevated : "transparent"
                            border.color: sourceRow.visualFocus ? Theme.accent : "transparent"
                            Behavior on color { ColorAnimation { duration: Theme.quick } }
                        }
                        contentItem: RowLayout {
                            spacing: 10
                            Rectangle {
                                Layout.preferredWidth: 20; Layout.preferredHeight: 20; radius: 5
                                color: sourceRow.selected ? Theme.accent : "transparent"
                                border.color: sourceRow.selected ? Theme.accent : Theme.line
                                Behavior on color { ColorAnimation { duration: Theme.quick } }
                                Glyph { anchors.centerIn: parent; name: "check"; width: 15; height: 15; ink: Theme.accentInk; visible: sourceRow.selected }
                            }
                            ColumnLayout {
                                Layout.fillWidth: true
                                spacing: 1
                                Text {
                                    Layout.fillWidth: true; text: sourceRow.modelData.name; color: Theme.text
                                    font.family: Theme.family; font.pixelSize: 13; font.weight: Font.Medium; elide: Text.ElideRight
                                }
                                Text {
                                    Layout.fillWidth: true
                                    text: (sourceRow.modelData.kind === "web" ? "番号检索  ·  " : sourceRow.modelData.kind === "json" ? "JSON 扩展  ·  " : "") + (library.searchState.failures[sourceRow.modelData.url] || sourceRow.modelData.url)
                                    color: Theme.subdued
                                    font.pixelSize: 11; elide: Text.ElideMiddle
                                }
                            }
                            Rectangle { Layout.preferredWidth: 6; Layout.preferredHeight: 6; radius: 3; color: sourceRow.modelData.enabled ? Theme.ok : Theme.subdued }
                            Text { text: sourceRow.modelData.enabled ? "已启用" : "已停用"; color: Theme.muted; font.family: Theme.family; font.pixelSize: 11 }
                        }
                    }
                }
                Text {
                    anchors.centerIn: parent; visible: sourcesList.count === 0; text: "还没有片源，可先导入清单"
                    color: Theme.muted; font.family: Theme.family; font.pixelSize: 13
                }
            }

            RowLayout {
                Layout.fillWidth: true
                spacing: 6
                MotionButton {
                    touch: 34
                    text: sheet.picks.length && sheet.picks.every(function(source) { return !source.enabled }) ? "启用" : "停用"
                    enabled: sheet.picks.length > 0
                    onClicked: sheet.preserveScroll(function() { library.toggleSources(sheet.selectedUrls) })
                }
                MotionButton { touch: 34; text: "检测接口"; enabled: sheet.picks.length === 1; onClicked: library.probeSource(sheet.selectedUrls[0]) }
                MotionButton {
                    touch: 34; text: "移除"; enabled: sheet.picks.length > 0
                    onClicked: sheet.preserveScroll(function() { library.removeSources(sheet.selectedUrls); sheet.selectedUrls = [] })
                }
                Item { Layout.fillWidth: true }
                Text { text: sheet.picks.length ? "已选 " + sheet.picks.length + " 个" : ""; color: Theme.muted; font.family: Theme.family; font.pixelSize: 12 }
            }

            Text { text: "批量导入"; color: Theme.text; font.family: Theme.family; font.pixelSize: 15; font.weight: Font.DemiBold }
            ScrollView {
                id: importScroll
                Layout.fillWidth: true
                Layout.preferredHeight: 100
                clip: true
                background: Rectangle { color: Theme.canvas; radius: 12; border.color: sourceText.activeFocus ? Theme.accent : Theme.line }
                TextArea {
                    id: sourceText
                    objectName: "sourceImportField"
                    padding: 10
                    color: Theme.text
                    placeholderTextColor: Theme.subdued
                    placeholderText: "粘贴片源 JSON、清单链接或「名称|接口地址」"
                    font.family: Theme.family
                    font.pixelSize: 12
                    selectByMouse: true
                    selectionColor: Theme.selected
                    selectedTextColor: Theme.text
                    wrapMode: TextEdit.WrapAnywhere
                    background: null
                }
            }
            RowLayout {
                Layout.fillWidth: true
                MotionButton {
                    objectName: "loadProvided"
                    text: "载入已提供的清单"
                    enabled: sourceText.text.trim().length === 0
                    onClicked: sourceText.text = library.providedSources()
                }
                Item { Layout.fillWidth: true }
                MotionButton {
                    objectName: "importManifestButton"
                    text: library.manifestBusy ? "下载中…" : "从清单链接导入"
                    enabled: !library.manifestBusy && /^https?:\/\/\S+$/i.test(sourceText.text.trim())
                    onClicked: library.importManifest(sourceText.text)
                }
                MotionButton {
                    objectName: "importSourcesButton"
                    text: "导入"; appearance: "primary"
                    enabled: !library.manifestBusy && sourceText.text.trim().length > 0
                    onClicked: library.importSources(sourceText.text)
                }
            }
            Text {
                Layout.fillWidth: true
                visible: text.length > 0
                text: library.sourceFeedback
                wrapMode: Text.Wrap
                color: Theme.muted; font.family: Theme.family; font.pixelSize: 12
            }
        }
    }
}
