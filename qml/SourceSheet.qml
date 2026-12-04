import QtQuick
import QtQuick.Controls.Basic
import QtQuick.Layouts

Popup {
    id: sheet
    objectName: "sourceSheet"
    property string filterText: ""
    readonly property var filteredSources: {
        const needle = filterText.trim().toLowerCase()
        if (!needle) return library.sources
        return library.sources.filter(function(source) {
            const tag = source.kind === "web" ? "番号检索 web" : source.kind === "json" ? "json 扩展" : "maccms"
            return source.name.toLowerCase().includes(needle)
                || source.url.toLowerCase().includes(needle)
                || tag.includes(needle)
        })
    }
    readonly property var picks: selectedUrls.map(function(url) {
        return library.sources.find(function(source) { return source.url === url })
    }).filter(function(source) { return source !== undefined })
    readonly property bool allVisibleSelected: filteredSources.length > 0 && filteredSources.every(function(source) {
        return selectedUrls.includes(source.url)
    })
    property var selectedUrls: []
    property real slideOffset: 0
    width: Math.min(560, parent.width - 28)
    height: parent.height - 28
    x: parent.width - width - 14
    y: 14
    padding: 0
    modal: true
    focus: true
    closePolicy: Popup.CloseOnEscape | Popup.CloseOnPressOutside
    onClosed: {
        selectedUrls = []
        filterText = ""
    }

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

    function toggleSelectAllVisible() {
        const visibleUrls = filteredSources.map(function(source) { return source.url })
        if (allVisibleSelected) {
            selectedUrls = selectedUrls.filter(function(url) { return !visibleUrls.includes(url) })
        } else {
            const merged = selectedUrls.slice()
            visibleUrls.forEach(function(url) {
                if (!merged.includes(url)) merged.push(url)
            })
            selectedUrls = merged
        }
    }

    enter: Transition {
        ParallelAnimation {
            NumberAnimation { property: "opacity"; from: 0; to: 1; duration: Theme.reveal }
            NumberAnimation { target: sheet; property: "slideOffset"; from: 60; to: 0; duration: Theme.reveal; easing.type: Easing.OutCubic }
        }
    }
    exit: Transition {
        ParallelAnimation {
            NumberAnimation { property: "opacity"; from: 1; to: 0; duration: 150 }
            NumberAnimation { target: sheet; property: "slideOffset"; to: 52; duration: 170; easing.type: Easing.InCubic }
        }
    }
    background: Rectangle {
        radius: Theme.radiusLg
        color: Theme.panel
        border.color: Theme.lineStrong
        transform: Translate { x: sheet.slideOffset }
    }
    contentItem: Item {
        transform: Translate { x: sheet.slideOffset }
        ColumnLayout {
            anchors.fill: parent
            anchors.margins: 22
            spacing: 12

            RowLayout {
                Layout.fillWidth: true
                spacing: 12
                Rectangle {
                    Layout.preferredWidth: 40; Layout.preferredHeight: 40; radius: 20
                    color: Theme.accentSoft
                    Glyph { anchors.centerIn: parent; name: "layers"; ink: Theme.accent }
                }
                ColumnLayout {
                    spacing: 2
                    Text { text: "片源管理"; color: Theme.text; font.family: Theme.family; font.pixelSize: 20; font.weight: Font.DemiBold }
                    Text {
                        text: library.enabledCount + " 个已启用  ·  共 " + library.sources.length + " 个片源"
                        color: Theme.muted; font.family: Theme.family; font.pixelSize: 12
                    }
                }
                Item { Layout.fillWidth: true }
                MotionButton { touch: 34; iconName: "close"; hint: "关闭片源管理"; appearance: "quiet"; onClicked: sheet.close() }
            }

            RowLayout {
                Layout.fillWidth: true
                spacing: 8
                TextField {
                    id: filterField
                    Layout.fillWidth: true
                    Layout.preferredHeight: 36
                    text: sheet.filterText
                    onTextChanged: sheet.filterText = text
                    font.family: Theme.family
                    font.pixelSize: 12
                    color: Theme.text
                    selectionColor: Theme.selected
                    selectedTextColor: Theme.text
                    placeholderText: "筛选片源名称、类型或接口地址…"
                    placeholderTextColor: Theme.subdued
                    selectByMouse: true
                    leftPadding: 34
                    rightPadding: 30
                    background: Rectangle {
                        radius: height / 2
                        color: Theme.canvas
                        border.width: filterField.activeFocus ? 1 : 0
                        border.color: Theme.lineAccent
                        Behavior on border.color { ColorAnimation { duration: Theme.quick } }
                        Glyph {
                            anchors.left: parent.left; anchors.leftMargin: 12; anchors.verticalCenter: parent.verticalCenter
                            width: 14; height: 14; name: "search"
                            ink: filterField.activeFocus ? Theme.accent : Theme.subdued
                        }
                    }
                    MotionButton {
                        visible: filterField.text.length > 0
                        anchors.right: parent.right; anchors.rightMargin: 5; anchors.verticalCenter: parent.verticalCenter
                        touch: 26; appearance: "quiet"; iconName: "close"; hint: "清空筛选"
                        onClicked: filterField.clear()
                    }
                }
                MotionButton {
                    touch: 34
                    text: sheet.allVisibleSelected ? "取消全选" : "全选"
                    appearance: "quiet"
                    enabled: sheet.filteredSources.length > 0
                    onClicked: sheet.toggleSelectAllVisible()
                }
            }

            Rectangle {
                Layout.fillWidth: true
                Layout.fillHeight: true
                Layout.minimumHeight: 110
                color: Theme.canvas
                radius: Theme.radiusMd
                ListView {
                    id: sourcesList
                    objectName: "sourceList"
                    anchors.fill: parent
                    anchors.margins: 6
                    spacing: 3
                    clip: true
                    model: sheet.filteredSources
                    ScrollBar.vertical: SlimScrollBar {}
                    delegate: ItemDelegate {
                        id: sourceRow
                        required property var modelData
                        readonly property bool selected: sheet.selectedUrls.includes(modelData.url)
                        readonly property string failureText: (library.searchState.failures && library.searchState.failures[modelData.url]) || ""
                        width: ListView.view.width - 8
                        implicitHeight: 50
                        leftPadding: 10; rightPadding: 10
                        hoverEnabled: true
                        Accessible.name: modelData.name + (modelData.enabled ? "，已启用" : "，已停用")
                        HoverHandler { cursorShape: Qt.PointingHandCursor }
                        onClicked: sheet.toggle(modelData.url)
                        background: Rectangle {
                            radius: Theme.radiusSm
                            color: sourceRow.selected ? Theme.selected : sourceRow.hovered ? Theme.elevated : "transparent"
                            Behavior on color { ColorAnimation { duration: Theme.quick } }
                        }
                        contentItem: RowLayout {
                            spacing: 10
                            Rectangle {
                                Layout.preferredWidth: 18; Layout.preferredHeight: 18; radius: 9
                                color: sourceRow.selected ? Theme.accent : "transparent"
                                border.color: sourceRow.selected ? Theme.accent : Theme.lineStrong
                                Behavior on color { ColorAnimation { duration: Theme.quick } }
                                Glyph { anchors.centerIn: parent; name: "check"; width: 12; height: 12; ink: Theme.accentInk; visible: sourceRow.selected }
                            }
                            ColumnLayout {
                                Layout.fillWidth: true
                                spacing: 2
                                opacity: sourceRow.modelData.enabled ? 1 : .52
                                Text {
                                    Layout.fillWidth: true; text: sourceRow.modelData.name; color: Theme.text
                                    font.family: Theme.family; font.pixelSize: 13; font.weight: Font.Medium; elide: Text.ElideRight
                                }
                                Text {
                                    Layout.fillWidth: true
                                    text: (sourceRow.modelData.kind === "web" ? "番号检索  ·  " : sourceRow.modelData.kind === "json" ? "JSON 扩展  ·  " : "") + (sourceRow.failureText || sourceRow.modelData.url)
                                    color: sourceRow.failureText ? Theme.danger : Theme.subdued
                                    font.family: Theme.family
                                    font.pixelSize: 11; elide: sourceRow.failureText ? Text.ElideRight : Text.ElideMiddle
                                }
                            }
                            Rectangle {
                                Layout.preferredHeight: 22
                                Layout.preferredWidth: badgeRow.implicitWidth + 14
                                radius: 11
                                color: sourceRow.modelData.enabled ? Theme.okSoft : "#12ffffff"
                                Row {
                                    id: badgeRow
                                    anchors.centerIn: parent
                                    spacing: 5
                                    Rectangle {
                                        width: 5; height: 5; radius: 2.5
                                        anchors.verticalCenter: parent.verticalCenter
                                        color: sourceRow.modelData.enabled ? Theme.ok : Theme.subdued
                                    }
                                    Text {
                                        text: sourceRow.modelData.enabled ? "已启用" : "已停用"
                                        color: sourceRow.modelData.enabled ? Theme.ok : Theme.subdued
                                        font.family: Theme.family; font.pixelSize: 11
                                    }
                                }
                            }
                        }
                    }
                }
                Text {
                    anchors.centerIn: parent
                    visible: sourcesList.count === 0
                    text: library.sources.length === 0 ? "还没有片源，可先导入清单" : "没有匹配的片源"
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

            Rectangle { Layout.fillWidth: true; Layout.preferredHeight: 1; color: Theme.line }

            Text { text: "批量导入"; color: Theme.text; font.family: Theme.family; font.pixelSize: 14; font.weight: Font.DemiBold }
            ScrollView {
                id: importScroll
                Layout.fillWidth: true
                Layout.preferredHeight: 92
                clip: true
                ScrollBar.vertical: SlimScrollBar {}
                background: Rectangle {
                    color: Theme.canvas
                    radius: Theme.radiusMd
                    border.width: sourceText.activeFocus ? 1 : 0
                    border.color: Theme.lineAccent
                    Behavior on border.color { ColorAnimation { duration: Theme.quick } }
                }
                TextArea {
                    id: sourceText
                    objectName: "sourceImportField"
                    padding: 12
                    color: Theme.text
                    placeholderTextColor: Theme.subdued
                    placeholderText: "粘贴片源 JSON、清单链接，或每行一个「名称|接口地址」"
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
                spacing: 8
                MotionButton {
                    objectName: "loadProvided"
                    touch: 36
                    text: "载入预置清单"
                    enabled: sourceText.text.trim().length === 0
                    onClicked: sourceText.text = library.providedSources()
                }
                Item { Layout.fillWidth: true }
                MotionButton {
                    objectName: "importManifestButton"
                    touch: 36
                    text: library.manifestBusy ? "下载中…" : "从链接导入"
                    enabled: !library.manifestBusy && /^https?:\/\/\S+$/i.test(sourceText.text.trim())
                    onClicked: library.importManifest(sourceText.text)
                }
                MotionButton {
                    objectName: "importSourcesButton"
                    touch: 36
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
