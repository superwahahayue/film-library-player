import QtQuick

Canvas {
    id: glyph
    property string name
    property color ink: Theme.muted
    implicitWidth: 18
    implicitHeight: 18
    onNameChanged: requestPaint()
    onInkChanged: requestPaint()
    onWidthChanged: requestPaint()
    onHeightChanged: requestPaint()

    onPaint: {
        const c = getContext("2d")
        c.reset()
        c.scale(width / 24, height / 24)
        c.strokeStyle = ink
        c.fillStyle = ink
        c.lineWidth = 1.75
        c.lineCap = "round"
        c.lineJoin = "round"
        c.beginPath()
        switch (name) {
        case "search":
            c.arc(10.5, 10.5, 5.8, 0, Math.PI * 2); c.moveTo(15, 15); c.lineTo(20, 20); break
        case "play":
            c.moveTo(8, 5); c.lineTo(19, 12); c.lineTo(8, 19); c.closePath(); c.fill(); return
        case "pause":
            c.fillRect(7, 5, 3.5, 14); c.fillRect(13.5, 5, 3.5, 14); return
        case "stop":
            c.fillRect(6, 6, 12, 12); return
        case "replay":
            c.arc(12, 12, 6.5, -2.4, Math.PI * 1.42); c.moveTo(6, 4); c.lineTo(6, 9); c.lineTo(11, 9); break
        case "folder":
            c.moveTo(3, 6); c.lineTo(10, 6); c.lineTo(12, 8); c.lineTo(21, 8); c.lineTo(21, 18); c.lineTo(3, 18); c.closePath(); break
        case "link":
            c.moveTo(10, 14); c.lineTo(14, 10); c.moveTo(8, 12); c.lineTo(5, 15);
            c.quadraticCurveTo(2, 18, 5, 20); c.quadraticCurveTo(7, 22, 10, 19); c.lineTo(13, 16);
            c.moveTo(11, 8); c.lineTo(14, 5); c.quadraticCurveTo(17, 2, 20, 5); c.quadraticCurveTo(22, 7, 19, 10); c.lineTo(16, 13); break
        case "layers":
            c.moveTo(12, 4); c.lineTo(21, 9); c.lineTo(12, 14); c.lineTo(3, 9); c.closePath();
            c.moveTo(3, 13); c.lineTo(12, 18); c.lineTo(21, 13); c.moveTo(3, 17); c.lineTo(12, 22); c.lineTo(21, 17); break
        case "film":
            c.rect(4, 5, 16, 14); c.moveTo(8, 5); c.lineTo(8, 19); c.moveTo(16, 5); c.lineTo(16, 19);
            c.moveTo(4, 10); c.lineTo(8, 10); c.moveTo(16, 10); c.lineTo(20, 10);
            c.moveTo(4, 14); c.lineTo(8, 14); c.moveTo(16, 14); c.lineTo(20, 14); break
        case "minimize":
            c.moveTo(6, 12); c.lineTo(18, 12); break
        case "maximize":
            c.rect(6, 6, 12, 12); break
        case "restore":
            c.rect(5, 8, 11, 11); c.moveTo(8, 5); c.lineTo(19, 5); c.lineTo(19, 16); break
        case "close":
            c.moveTo(6, 6); c.lineTo(18, 18); c.moveTo(18, 6); c.lineTo(6, 18); break
        case "chevron":
            c.moveTo(7, 10); c.lineTo(12, 15); c.lineTo(17, 10); break
        case "arrow":
            c.moveTo(5, 12); c.lineTo(19, 12); c.moveTo(13, 6); c.lineTo(19, 12); c.lineTo(13, 18); break
        case "fullscreen":
            c.moveTo(9, 4); c.lineTo(4, 4); c.lineTo(4, 9); c.moveTo(15, 4); c.lineTo(20, 4); c.lineTo(20, 9);
            c.moveTo(4, 15); c.lineTo(4, 20); c.lineTo(9, 20); c.moveTo(20, 15); c.lineTo(20, 20); c.lineTo(15, 20); break
        case "exitFull":
            c.moveTo(4, 9); c.lineTo(9, 9); c.lineTo(9, 4); c.moveTo(15, 4); c.lineTo(15, 9); c.lineTo(20, 9);
            c.moveTo(9, 20); c.lineTo(9, 15); c.lineTo(4, 15); c.moveTo(20, 15); c.lineTo(15, 15); c.lineTo(15, 20); break
        case "volume": case "mute":
            c.moveTo(4, 9); c.lineTo(8, 9); c.lineTo(12, 5); c.lineTo(12, 19); c.lineTo(8, 15); c.lineTo(4, 15); c.closePath();
            if (name === "mute") {
                c.moveTo(16, 9); c.lineTo(21, 15); c.moveTo(21, 9); c.lineTo(16, 15)
            } else {
                c.moveTo(15, 9); c.quadraticCurveTo(18, 12, 15, 15); c.moveTo(18, 6); c.quadraticCurveTo(23, 12, 18, 18)
            }
            break
        case "check":
            c.moveTo(5, 12); c.lineTo(10, 17); c.lineTo(19, 7); break
        }
        c.stroke()
    }
}
