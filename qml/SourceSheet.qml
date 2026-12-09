import QtQuick
import QtQuick.Controls.Basic
import QtQuick.Dialogs
import QtQuick.Layouts

Popup {
    id: sheet
    objectName: "sourceSheet"
    FileDialog {
        id: exportBackupDialog
        title: "导出 Vesper 配置备份"
        fileMode: FileDialog.SaveFile
        defaultSuffix: "json"
        nameFilters: ["JSON 备份 (*.json)"]
        onAccepted: library.exportConfig(selectedFile)
    }
    FileDialog {
        id: importBackupDialog
        title: "导入 Vesper 配置备份"
        nameFilters: ["JSON 备份 (*.json)", "所有文件 (*)"]
        onAccepted: library.importConfig(selectedFile)
    }
    property int activeTab: 0
    property string filterText: ""
    property string pluginFilterText: ""
    readonly property var filteredSources: {
        const needle = filterText.trim().toLowerCase()
        if (!needle) return library.sources
        return library.sources.filter(function(source) {
            const tag = (source.category || (source.kind === "web" ? "网页" : source.kind === "json" ? "json 扩展" : "maccms")).toLowerCase()
            return source.name.toLowerCase().includes(needle)
                || source.url.toLowerCase().includes(needle)
                || tag.includes(needle)
        })
    }
    readonly property var filteredPlugins: {
        const needle = pluginFilterText.trim().toLowerCase()
        if (!needle) return library.repoPlugins
        return library.repoPlugins.filter(function(item) {
            return item.name.toLowerCase().includes(needle)
                || item.category.toLowerCase().includes(needle)
                || item.description.toLowerCase().includes(needle)
                || item.repoName.toLowerCase().includes(needle)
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
    width: Math.min(580, parent.width - 28)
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
        pluginFilterText = ""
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
    ConfirmDialog {
        id: srcConfirm
        parent: sheet.parent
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
                    Text { text: "片源与插件"; color: Theme.text; font.family: Theme.family; font.pixelSize: 20; font.weight: Font.DemiBold }
                    Text {
                        text: sheet.activeTab === 0
                              ? library.enabledCount + " 个已启用  ·  共 " + library.sources.length + " 个片源"
                              : library.pluginRepos.length + " 个插件仓库  ·  " + library.repoPlugins.length + " 个可用插件"
                        color: Theme.muted; font.family: Theme.family; font.pixelSize: 12
                    }
                }
                Item { Layout.fillWidth: true }
                MotionButton { touch: 30; text: "导入备份"; appearance: "quiet"; hint: "导入片源、收藏与观看历史 JSON 备份"; onClicked: importBackupDialog.open() }
                MotionButton { touch: 30; text: "导出备份"; appearance: "quiet"; hint: "导出片源、收藏与观看历史（可同步至安卓端）"; onClicked: exportBackupDialog.open() }
                MotionButton { touch: 34; iconName: "close"; hint: "关闭片源管理"; appearance: "quiet"; onClicked: sheet.close() }
            }

            Rectangle {
                Layout.fillWidth: true
                Layout.preferredHeight: 38
                radius: 19
                color: Theme.canvas
                RowLayout {
                    anchors.fill: parent
                    anchors.margins: 3
                    spacing: 4
                    MotionButton {
                        objectName: "sourcesTabButton"
                        Layout.fillWidth: true
                        touch: 32
                        text: "已添加片源 (" + library.sources.length + ")"
                        appearance: sheet.activeTab === 0 ? "secondary" : "quiet"
                        onClicked: sheet.activeTab = 0
                    }
                    MotionButton {
                        objectName: "pluginRepoTabButton"
                        Layout.fillWidth: true
                        touch: 32
                        text: library.updatablePluginCount > 0
                              ? "插件仓库 · " + library.updatablePluginCount + " 可更新"
                              : "插件仓库 (" + library.repoPlugins.length + ")"
                        appearance: sheet.activeTab === 1 ? "secondary" : "quiet"
                        activeDot: library.updatablePluginCount > 0
                        onClicked: sheet.activeTab = 1
                    }
                }
            }

            StackLayout {
                Layout.fillWidth: true
                Layout.fillHeight: true
                currentIndex: sheet.activeTab

                ColumnLayout {
                    spacing: 12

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
                                            text: (sourceRow.modelData.category ? sourceRow.modelData.category + "  ·  " : "") + (sourceRow.failureText || sourceRow.modelData.url)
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
                            text: library.sources.length === 0 ? "还没有片源，可先导入清单或前往插件仓库安装" : "没有匹配的片源"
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
                            onClicked: {
                                const urls = sheet.selectedUrls.slice()
                                srcConfirm.ask(
                                    "移除已选片源",
                                    "确认移除选中的 " + urls.length + " 个片源吗？后续可通过插件仓库或配置备份恢复。",
                                    "移除",
                                    function() {
                                        sheet.preserveScroll(function() {
                                            library.removeSources(urls)
                                            sheet.selectedUrls = []
                                        })
                                    }
                                )
                            }
                        }
                        Item { Layout.fillWidth: true }
                        SpinRing { Layout.preferredWidth: 16; Layout.preferredHeight: 16; running: library.healthState.busy }
                        MotionButton {
                            objectName: "probeAllButton"
                            touch: 34
                            text: library.healthState.busy ? "测活中…" : "一键测活"
                            appearance: "quiet"
                            hint: "并发检测全部已启用片源的连通性"
                            enabled: !library.healthState.busy && library.enabledCount > 0
                            onClicked: library.probeAllSources()
                        }
                        MotionButton {
                            objectName: "disableFailedButton"
                            visible: !library.healthState.busy && library.healthState.failedCount > 0
                            touch: 34
                            text: "停用失效 (" + library.healthState.failedCount + ")"
                            appearance: "secondary"
                            onClicked: sheet.preserveScroll(function() { library.disableFailedSources() })
                        }
                        Text {
                            visible: sheet.picks.length > 0
                            text: "已选 " + sheet.picks.length
                            color: Theme.muted; font.family: Theme.family; font.pixelSize: 12
                        }
                    }

                    Rectangle { Layout.fillWidth: true; Layout.preferredHeight: 1; color: Theme.line }

                    Text { text: "批量导入"; color: Theme.text; font.family: Theme.family; font.pixelSize: 14; font.weight: Font.DemiBold }
                    ScrollView {
                        id: importScroll
                        Layout.fillWidth: true
                        Layout.preferredHeight: 86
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

                ColumnLayout {
                    objectName: "pluginRepoTab"
                    spacing: 11

                    RowLayout {
                        Layout.fillWidth: true
                        spacing: 8
                        TextField {
                            id: repoUrlField
                            objectName: "repoUrlField"
                            Layout.fillWidth: true
                            Layout.preferredHeight: 36
                            font.family: Theme.family
                            font.pixelSize: 12
                            color: Theme.text
                            selectionColor: Theme.selected
                            selectedTextColor: Theme.text
                            placeholderText: "输入短代码（official / cxxx）、owner/repo 或链接…"
                            placeholderTextColor: Theme.subdued
                            selectByMouse: true
                            leftPadding: 14
                            rightPadding: 14
                            onAccepted: {
                                if (!library.pluginBusy && text.trim().length > 0) {
                                    library.addRepo(text)
                                    clear()
                                }
                            }
                            background: Rectangle {
                                radius: height / 2
                                color: Theme.canvas
                                border.width: repoUrlField.activeFocus ? 1 : 0
                                border.color: Theme.lineAccent
                                Behavior on border.color { ColorAnimation { duration: Theme.quick } }
                            }
                        }
                        MotionButton {
                            objectName: "addRepoButton"
                            touch: 36
                            text: "添加仓库"
                            enabled: !library.pluginBusy && repoUrlField.text.trim().length > 0
                            onClicked: {
                                library.addRepo(repoUrlField.text)
                                repoUrlField.clear()
                            }
                        }
                        MotionButton {
                            objectName: "refreshReposButton"
                            touch: 36
                            iconName: "replay"
                            hint: "同步全部仓库与检查更新"
                            appearance: "quiet"
                            enabled: !library.pluginBusy
                            onClicked: library.refreshRepos()
                        }
                    }

                    Flow {
                        Layout.fillWidth: true
                        spacing: 6
                        Repeater {
                            model: library.pluginRepos
                            delegate: Rectangle {
                                required property var modelData
                                height: 26
                                width: chipRow.implicitWidth + 16
                                radius: 13
                                color: modelData.error ? "#1eff9b8e" : Theme.canvas
                                Row {
                                    id: chipRow
                                    anchors.centerIn: parent
                                    spacing: 6
                                    Rectangle {
                                        width: 5; height: 5; radius: 2.5
                                        anchors.verticalCenter: parent.verticalCenter
                                        color: modelData.error ? Theme.danger : Theme.accent
                                    }
                                    Text {
                                        text: modelData.name + (modelData.count ? " (" + modelData.count + ")" : "")
                                        color: modelData.error ? Theme.danger : Theme.muted
                                        font.family: Theme.family; font.pixelSize: 11
                                        anchors.verticalCenter: parent.verticalCenter
                                    }
                                    Item {
                                        visible: !modelData.isDefault
                                        width: 14; height: 14
                                        anchors.verticalCenter: parent.verticalCenter
                                        Glyph { anchors.centerIn: parent; width: 10; height: 10; name: "close"; ink: Theme.subdued }
                                        MouseArea {
                                            anchors.fill: parent
                                            cursorShape: Qt.PointingHandCursor
                                            onClicked: library.removeRepo(modelData.url)
                                        }
                                    }
                                }
                            }
                        }
                    }

                    RowLayout {
                        Layout.fillWidth: true
                        spacing: 8
                        TextField {
                            id: pluginFilterField
                            Layout.fillWidth: true
                            Layout.preferredHeight: 34
                            text: sheet.pluginFilterText
                            onTextChanged: sheet.pluginFilterText = text
                            font.family: Theme.family
                            font.pixelSize: 12
                            color: Theme.text
                            selectionColor: Theme.selected
                            selectedTextColor: Theme.text
                            placeholderText: "筛选插件名称、分类或简介…"
                            placeholderTextColor: Theme.subdued
                            selectByMouse: true
                            leftPadding: 32
                            rightPadding: 28
                            background: Rectangle {
                                radius: height / 2
                                color: Theme.canvas
                                border.width: pluginFilterField.activeFocus ? 1 : 0
                                border.color: Theme.lineAccent
                                Behavior on border.color { ColorAnimation { duration: Theme.quick } }
                                Glyph {
                                    anchors.left: parent.left; anchors.leftMargin: 11; anchors.verticalCenter: parent.verticalCenter
                                    width: 14; height: 14; name: "search"
                                    ink: pluginFilterField.activeFocus ? Theme.accent : Theme.subdued
                                }
                            }
                            MotionButton {
                                visible: pluginFilterField.text.length > 0
                                anchors.right: parent.right; anchors.rightMargin: 4; anchors.verticalCenter: parent.verticalCenter
                                touch: 24; appearance: "quiet"; iconName: "close"; hint: "清空筛选"
                                onClicked: pluginFilterField.clear()
                            }
                        }
                        MotionButton {
                            visible: library.updatablePluginCount > 0
                            touch: 34
                            text: "全部更新 (" + library.updatablePluginCount + ")"
                            appearance: "primary"
                            enabled: !library.pluginBusy
                            onClicked: library.updateAllPlugins()
                        }
                        SpinRing { Layout.preferredWidth: 18; Layout.preferredHeight: 18; running: library.pluginBusy }
                    }

                    Rectangle {
                        Layout.fillWidth: true
                        Layout.fillHeight: true
                        Layout.minimumHeight: 180
                        color: Theme.canvas
                        radius: Theme.radiusMd
                        ListView {
                            id: repoPluginList
                            objectName: "repoPluginList"
                            anchors.fill: parent
                            anchors.margins: 6
                            spacing: 4
                            clip: true
                            model: sheet.filteredPlugins
                            ScrollBar.vertical: SlimScrollBar {}
                            delegate: Rectangle {
                                id: pluginCard
                                required property var modelData
                                width: ListView.view.width - 8
                                implicitHeight: 66
                                radius: Theme.radiusSm
                                color: cardHover.hovered ? Theme.elevated : "transparent"
                                Behavior on color { ColorAnimation { duration: Theme.quick } }
                                HoverHandler { id: cardHover }

                                RowLayout {
                                    anchors.fill: parent
                                    anchors.leftMargin: 12
                                    anchors.rightMargin: 10
                                    spacing: 10

                                    ColumnLayout {
                                        Layout.fillWidth: true
                                        spacing: 4
                                        RowLayout {
                                            Layout.fillWidth: true
                                            spacing: 6
                                            Text {
                                                text: pluginCard.modelData.name
                                                color: Theme.text
                                                font.family: Theme.family
                                                font.pixelSize: 13
                                                font.weight: Font.DemiBold
                                                elide: Text.ElideRight
                                            }
                                            Rectangle {
                                                Layout.preferredHeight: 18
                                                Layout.preferredWidth: catLabel.implicitWidth + 12
                                                radius: 9
                                                color: Theme.accentSoft
                                                Text {
                                                    id: catLabel
                                                    anchors.centerIn: parent
                                                    text: pluginCard.modelData.category
                                                    color: Theme.accent
                                                    font.family: Theme.family
                                                    font.pixelSize: 10
                                                }
                                            }
                                            Rectangle {
                                                visible: pluginCard.modelData.kind === "py_plugin"
                                                Layout.preferredHeight: 18
                                                Layout.preferredWidth: pyLabel.implicitWidth + 10
                                                radius: 9
                                                color: "#1cffffff"
                                                Text {
                                                    id: pyLabel
                                                    anchors.centerIn: parent
                                                    text: "脚本"
                                                    color: Theme.muted
                                                    font.family: Theme.family
                                                    font.pixelSize: 10
                                                }
                                            }
                                            Text {
                                                text: pluginCard.modelData.hasUpdate
                                                      ? "v" + pluginCard.modelData.installedVersion + " → v" + pluginCard.modelData.version
                                                      : "v" + pluginCard.modelData.version
                                                color: pluginCard.modelData.hasUpdate ? Theme.accent : Theme.subdued
                                                font.family: Theme.monoFamily
                                                font.pixelSize: 10
                                            }
                                            Item { Layout.fillWidth: true }
                                        }
                                        Text {
                                            Layout.fillWidth: true
                                            text: pluginCard.modelData.description || pluginCard.modelData.repoName
                                            color: Theme.subdued
                                            font.family: Theme.family
                                            font.pixelSize: 11
                                            elide: Text.ElideRight
                                        }
                                    }

                                    MotionButton {
                                        touch: 32
                                        text: pluginCard.modelData.hasUpdate ? "更新"
                                              : pluginCard.modelData.installed ? "卸载"
                                              : "安装"
                                        appearance: pluginCard.modelData.hasUpdate || !pluginCard.modelData.installed ? "primary" : "quiet"
                                        enabled: !library.pluginBusy
                                        onClicked: {
                                            if (pluginCard.modelData.hasUpdate || !pluginCard.modelData.installed)
                                                library.installPlugin(pluginCard.modelData.repoUrl, pluginCard.modelData.id)
                                            else
                                                library.uninstallPlugin(pluginCard.modelData.id)
                                        }
                                    }
                                }
                            }
                        }
                        Text {
                            anchors.centerIn: parent
                            visible: repoPluginList.count === 0
                            text: library.pluginBusy ? "正在拉取插件清单…" : "没有匹配的插件，可点击右上角刷新仓库"
                            color: Theme.muted; font.family: Theme.family; font.pixelSize: 13
                        }
                    }

                    Text {
                        Layout.fillWidth: true
                        visible: text.length > 0
                        text: library.pluginFeedback
                        wrapMode: Text.Wrap
                        color: Theme.muted; font.family: Theme.family; font.pixelSize: 12
                    }
                }
            }
        }
    }
}
