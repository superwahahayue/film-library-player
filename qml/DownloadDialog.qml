import QtQuick
import QtQuick.Controls.Basic
import QtQuick.Dialogs
import QtQuick.Layouts

Popup {
    id: popup
    objectName: "downloadDialog"

    function formatBytes(value) {
        const n = Number(value) || 0
        if (n <= 0) return "0 B"
        if (n < 1024) return n + " B"
        if (n < 1048576) return (n / 1024).toFixed(1) + " KB"
        if (n < 1073741824) return (n / 1048576).toFixed(1) + " MB"
        return (n / 1073741824).toFixed(2) + " GB"
    }

    function statusText(item) {
        if (item.status === "queued") return "排队中"
        if (item.status === "downloading") {
            return item.progress >= 0 ? "下载中 " + Math.round(item.progress * 100) + "%" : "下载中"
        }
        if (item.status === "done") return "已完成"
        if (item.status === "cancelled") return "已取消"
        return "失败"
    }

    function sizeText(item) {
        if (item.status === "error") return item.error || "下载失败"
        if (item.status === "cancelled") return "任务已取消"
        if (item.status === "queued") return "等待空闲下载槽…"
        if (item.status === "done") {
            const bytes = formatBytes(item.downloaded)
            return bytes !== "0 B" ? (bytes + " · 离线可播 · 双击直接播放") : "离线可播 · 双击直接播放"
        }
        if (item.total > 0) return formatBytes(item.downloaded) + " / " + formatBytes(item.total)
        if (item.downloaded > 0 && item.progress >= 0.02) {
            return formatBytes(item.downloaded) + " / 约 " + formatBytes(item.downloaded / item.progress)
        }
        if (item.downloaded > 0) return "已下载 " + formatBytes(item.downloaded)
        return "正在连接视频流…"
    }

    function speedText(item) {
        if (item.status === "downloading" && item.speed > 0)
            return formatBytes(item.speed) + "/s"
        return ""
    }

    function totalSpeed() {
        const items = library.downloads || []
        let sum = 0
        for (let i = 0; i < items.length; i++) {
            if (items[i].status === "downloading" && items[i].speed > 0)
                sum += Number(items[i].speed) || 0
        }
        return sum
    }

    FolderDialog {
        id: downloadFolderDialog
        title: "选择视频下载保存目录"
        currentFolder: library.downloadConfig.dirUrl
        onAccepted: {
            library.setDownloadDir(selectedFolder.toString())
            dirField.text = library.downloadConfig.dir
        }
    }
    ConfirmDialog {
        id: dlConfirm
        parent: popup.parent
    }
    Connections {
        target: library
        function onDownloadsChanged() {
            if (!dirField.activeFocus)
                dirField.text = library.downloadConfig.dir
        }
    }

    width: Math.min(640, parent.width - 40)
    height: Math.min(600, parent.height - 48)
    x: Math.round((parent.width - width) / 2)
    y: Math.round((parent.height - height) / 2)
    padding: 24
    modal: true
    focus: true
    onOpened: dirField.text = library.downloadConfig.dir
    enter: Transition {
        ParallelAnimation {
            NumberAnimation { property: "opacity"; from: 0; to: 1; duration: Theme.quick }
            NumberAnimation { property: "scale"; from: .96; to: 1; duration: Theme.reveal; easing.type: Easing.OutCubic }
        }
    }
    exit: Transition { NumberAnimation { property: "opacity"; from: 1; to: 0; duration: Theme.quick } }
    background: Rectangle { color: Theme.panel; radius: Theme.radiusLg; border.color: Theme.lineStrong }

    contentItem: ColumnLayout {
        spacing: 14

        RowLayout {
            Layout.fillWidth: true
            spacing: 12
            Rectangle {
                Layout.preferredWidth: 38; Layout.preferredHeight: 38; radius: 19
                color: Theme.accentSoft
                Glyph { anchors.centerIn: parent; name: "download"; ink: Theme.accent }
            }
            ColumnLayout {
                spacing: 2
                RowLayout {
                    spacing: 8
                    Text { text: "下载管理"; color: Theme.text; font.family: Theme.family; font.pixelSize: 18; font.weight: Font.DemiBold }
                    Rectangle {
                        readonly property real speed: popup.totalSpeed()
                        visible: speed > 0
                        Layout.preferredHeight: 20
                        Layout.preferredWidth: totalSpeedLabel.implicitWidth + 14
                        radius: 10
                        color: Theme.accentSoft
                        Text {
                            id: totalSpeedLabel
                            anchors.centerIn: parent
                            text: "↓ " + popup.formatBytes(parent.speed) + "/s"
                            color: Theme.accent
                            font.family: Theme.monoFamily; font.pixelSize: 11; font.weight: Font.DemiBold
                        }
                    }
                }
                Text { text: "支持 HTTP 直链下载与 HLS (.m3u8) 无损封装为 MP4"; color: Theme.subdued; font.family: Theme.family; font.pixelSize: 11 }
            }
            Item { Layout.fillWidth: true }
            MotionButton { touch: 34; iconName: "close"; hint: "关闭下载管理"; appearance: "quiet"; onClicked: popup.close() }
        }

        Rectangle {
            Layout.fillWidth: true
            Layout.preferredHeight: configCol.implicitHeight + 24
            radius: Theme.radiusMd
            color: Theme.canvas
            ColumnLayout {
                id: configCol
                anchors.fill: parent
                anchors.margins: 12
                spacing: 10
                RowLayout {
                    Layout.fillWidth: true
                    spacing: 6
                    Text { text: "保存位置"; color: Theme.muted; font.family: Theme.family; font.pixelSize: 12; Layout.preferredWidth: 60 }
                    TextField {
                        id: dirField
                        objectName: "downloadDirField"
                        Layout.fillWidth: true
                        Layout.preferredHeight: 34
                        leftPadding: 12; rightPadding: 12
                        text: library.downloadConfig.dir
                        color: Theme.text; font.family: Theme.family; font.pixelSize: 12
                        selectionColor: Theme.selected; selectedTextColor: Theme.text
                        placeholderText: "选择或输入视频保存目录"
                        placeholderTextColor: Theme.subdued
                        selectByMouse: true
                        onAccepted: {
                            if (text.trim() !== library.downloadConfig.dir)
                                library.setDownloadDir(text)
                            text = library.downloadConfig.dir
                        }
                        background: Rectangle {
                            color: Theme.panel; radius: Theme.radiusSm
                            border.width: 1
                            border.color: dirField.activeFocus ? Theme.lineAccent : Theme.line
                        }
                    }
                    MotionButton { touch: 34; text: "更改"; appearance: "quiet"; onClicked: downloadFolderDialog.open() }
                    MotionButton { touch: 34; text: "打开"; appearance: "quiet"; onClicked: library.openDownloadDir() }
                    MotionButton {
                        visible: library.downloadConfig.custom
                        touch: 34; text: "默认"; appearance: "quiet"
                        onClicked: library.resetDownloadDir()
                    }
                }
                RowLayout {
                    Layout.fillWidth: true
                    spacing: 6
                    Text { text: "新建链接"; color: Theme.muted; font.family: Theme.family; font.pixelSize: 12; Layout.preferredWidth: 60 }
                    TextField {
                        id: quickUrlField
                        objectName: "downloadUrlField"
                        Layout.fillWidth: true
                        Layout.preferredHeight: 34
                        leftPadding: 12; rightPadding: 12
                        color: Theme.text; font.family: Theme.family; font.pixelSize: 12
                        selectionColor: Theme.selected; selectedTextColor: Theme.text
                        placeholderText: "粘贴 HTTP(S) 视频直链或 .m3u8 地址直接下载"
                        placeholderTextColor: Theme.subdued
                        selectByMouse: true
                        onAccepted: {
                            if (library.downloadUrl(text, "")) clear()
                        }
                        background: Rectangle {
                            color: Theme.panel; radius: Theme.radiusSm
                            border.width: 1
                            border.color: quickUrlField.activeFocus ? Theme.lineAccent : Theme.line
                        }
                    }
                    MotionButton {
                        touch: 34; text: "下载"; iconName: "download"; appearance: "primary"
                        enabled: quickUrlField.text.trim().length > 0
                        onClicked: {
                            if (library.downloadUrl(quickUrlField.text, ""))
                                quickUrlField.clear()
                        }
                    }
                }
            }
        }

        Item {
            Layout.fillWidth: true
            Layout.fillHeight: true

            ListView {
                id: downloadList
                objectName: "downloadList"
                anchors.fill: parent
                clip: true
                spacing: 8
                model: library.downloads
                ScrollBar.vertical: SlimScrollBar {}

                delegate: Rectangle {
                    required property var modelData
                    readonly property string liveSpeed: popup.speedText(modelData)
                    width: downloadList.width - 10
                    implicitHeight: itemCol.implicitHeight + 24
                    radius: Theme.radiusMd
                    color: (modelData.status === "done" && cardDoubleClick.containsMouse) ? Theme.elevated : Theme.canvas
                    border.width: 1
                    border.color: modelData.status === "error" ? "#38ff9b8e"
                                  : modelData.status === "downloading" ? "#33ffbf86"
                                  : modelData.status === "done" ? "#268fd4a4"
                                  : Theme.line
                    Behavior on color { ColorAnimation { duration: Theme.quick } }

                    MouseArea {
                        id: cardDoubleClick
                        anchors.fill: parent
                        enabled: modelData.status === "done"
                        hoverEnabled: modelData.status === "done"
                        cursorShape: modelData.status === "done" ? Qt.PointingHandCursor : Qt.ArrowCursor
                        onDoubleClicked: {
                            library.playDownloadedFile(modelData.path)
                            popup.close()
                        }
                    }

                    ColumnLayout {
                        id: itemCol
                        anchors.fill: parent
                        anchors.margins: 12
                        spacing: modelData.status === "done" ? 6 : 8

                        RowLayout {
                            Layout.fillWidth: true
                            spacing: 10
                            Text {
                                Layout.fillWidth: true
                                text: modelData.title
                                color: Theme.text; font.family: Theme.family; font.pixelSize: 14; font.weight: Font.Medium
                                elide: Text.ElideRight; textFormat: Text.PlainText
                            }
                            Rectangle {
                                Layout.preferredHeight: 22
                                Layout.preferredWidth: badgeText.implicitWidth + 16
                                radius: 11
                                color: modelData.status === "done" ? Theme.okSoft
                                       : modelData.status === "error" ? "#22ff9b8e"
                                       : modelData.status === "downloading" ? Theme.accentSoft
                                       : Theme.elevated
                                Text {
                                    id: badgeText
                                    anchors.centerIn: parent
                                    text: popup.statusText(modelData)
                                    color: modelData.status === "done" ? Theme.ok
                                           : modelData.status === "error" ? Theme.danger
                                           : modelData.status === "downloading" ? Theme.accent
                                           : Theme.muted
                                    font.family: Theme.family; font.pixelSize: 11; font.weight: Font.Medium
                                }
                            }
                        }

                        Rectangle {
                            visible: modelData.status !== "done"
                            Layout.fillWidth: true
                            Layout.preferredHeight: 4
                            radius: 2
                            color: Theme.elevated
                            clip: true
                            Rectangle {
                                height: parent.height
                                radius: 2
                                width: modelData.status === "downloading" && modelData.progress < 0 ? parent.width * 0.35
                                       : parent.width * Math.max(0, Math.min(1, modelData.progress))
                                x: modelData.status === "downloading" && modelData.progress < 0 ? pulsePos : 0
                                color: modelData.status === "error" ? Theme.danger : Theme.accent
                                Behavior on width {
                                    enabled: !(modelData.status === "downloading" && modelData.progress < 0)
                                    NumberAnimation { duration: 160; easing.type: Easing.OutCubic }
                                }
                                property real pulsePos: 0
                                SequentialAnimation on pulsePos {
                                    running: modelData.status === "downloading" && modelData.progress < 0
                                    loops: Animation.Infinite
                                    NumberAnimation { from: -60; to: downloadList.width; duration: 1300; easing.type: Easing.InOutQuad }
                                }
                            }
                        }

                        RowLayout {
                            Layout.fillWidth: true
                            spacing: 8
                            Text {
                                Layout.fillWidth: true
                                text: popup.sizeText(modelData)
                                color: modelData.status === "error" ? Theme.danger
                                       : modelData.status === "downloading" ? Theme.muted
                                       : Theme.subdued
                                font.family: (modelData.status === "downloading" || modelData.status === "done") ? Theme.monoFamily : Theme.family
                                font.pixelSize: 12; elide: Text.ElideMiddle
                                textFormat: Text.PlainText
                            }
                            Rectangle {
                                visible: liveSpeed.length > 0
                                Layout.preferredHeight: 20
                                Layout.preferredWidth: speedLabel.implicitWidth + 12
                                radius: 10
                                color: Theme.accentSoft
                                Text {
                                    id: speedLabel
                                    anchors.centerIn: parent
                                    text: liveSpeed
                                    color: Theme.accent
                                    font.family: Theme.monoFamily; font.pixelSize: 11; font.weight: Font.DemiBold
                                }
                            }
                            MotionButton {
                                visible: modelData.status === "done"
                                touch: 28; text: "播放"; appearance: "primary"
                                onClicked: { library.playDownloadedFile(modelData.path); popup.close() }
                            }
                            MotionButton {
                                visible: modelData.status === "done"
                                touch: 28; text: "定位"; appearance: "quiet"
                                onClicked: library.revealDownloadedFile(modelData.path)
                            }
                            MotionButton {
                                visible: modelData.status === "queued" || modelData.status === "downloading"
                                touch: 28; text: "取消"; appearance: "quiet"
                                onClicked: library.cancelDownload(modelData.id)
                            }
                            MotionButton {
                                visible: modelData.status === "error" || modelData.status === "cancelled"
                                touch: 28; text: "重试"; appearance: "quiet"
                                onClicked: library.retryDownload(modelData.id)
                            }
                            MotionButton {
                                visible: modelData.status !== "queued" && modelData.status !== "downloading"
                                touch: 28; text: "移除"; appearance: "quiet"
                                onClicked: {
                                    const targetId = modelData.id
                                    const targetTitle = modelData.title
                                    dlConfirm.ask(
                                        "移除下载记录",
                                        "确认从列表移除「" + targetTitle + "」吗？（已保存的本地 MP4 文件不会被删除）",
                                        "移除",
                                        function() { library.removeDownload(targetId) }
                                    )
                                }
                            }
                        }
                    }
                }
            }

            ColumnLayout {
                anchors.centerIn: parent
                width: Math.min(340, parent.width - 32)
                spacing: 8
                visible: downloadList.count === 0
                Rectangle {
                    Layout.alignment: Qt.AlignHCenter
                    Layout.preferredWidth: 48; Layout.preferredHeight: 48; radius: 24
                    color: Theme.accentSoft
                    Glyph { anchors.centerIn: parent; width: 20; height: 20; name: "download"; ink: Theme.accent }
                }
                Text {
                    Layout.fillWidth: true
                    horizontalAlignment: Text.AlignHCenter
                    text: "暂无下载任务"
                    color: Theme.text; font.family: Theme.family; font.pixelSize: 14; font.weight: Font.DemiBold
                }
                Text {
                    Layout.fillWidth: true
                    horizontalAlignment: Text.AlignHCenter
                    text: "选中任意影片后点击「下载」，或在播放视频时点击控制栏的下载图标，即可将视频保存到本地。"
                    color: Theme.subdued; font.family: Theme.family; font.pixelSize: 12; lineHeight: 1.45; wrapMode: Text.Wrap
                }
            }
        }

        RowLayout {
            Layout.fillWidth: true
            spacing: 8
            Text {
                text: library.activeDownloadCount > 0
                      ? "正在进行 " + library.activeDownloadCount + " 个任务"
                      : "共 " + downloadList.count + " 条记录"
                color: Theme.subdued; font.family: Theme.family; font.pixelSize: 12
            }
            Item { Layout.fillWidth: true }
            MotionButton {
                touch: 34; text: "清空已完成"; appearance: "quiet"
                enabled: downloadList.count > library.activeDownloadCount
                onClicked: dlConfirm.ask(
                    "清空已完成记录",
                    "将清理列表中所有非下载中的记录（已保存的本地视频文件会保留在硬盘中）。",
                    "清空",
                    function() { library.clearFinishedDownloads() }
                )
            }
            MotionButton { touch: 34; text: "关闭"; onClicked: popup.close() }
        }
    }
}
