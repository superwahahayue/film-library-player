import QtQuick
import QtQuick.Shapes

Item {
    id: glyph
    property string name: ""
    property color ink: Theme.muted
    implicitWidth: 18
    implicitHeight: 18

    readonly property bool filledIcon: name === "play" || name === "pause" || name === "stop" || name === "starFill" || name === "next" || name === "prev"
    readonly property string svgPath: {
        switch (name) {
        case "search":
            return "M 16.5 10.5 A 6 6 0 1 1 4.5 10.5 A 6 6 0 1 1 16.5 10.5 M 15 15 L 20 20"
        case "play":
            return "M 7.5 5.2 L 19.2 12 L 7.5 18.8 Z"
        case "pause":
            return "M 6.5 5.2 L 10.2 5.2 L 10.2 18.8 L 6.5 18.8 Z M 13.8 5.2 L 17.5 5.2 L 17.5 18.8 L 13.8 18.8 Z"
        case "stop":
            return "M 6.2 6.2 L 17.8 6.2 L 17.8 17.8 L 6.2 17.8 Z"
        case "replay":
            return "M 5.6 10.5 A 6.6 6.6 0 1 1 6.8 16.2 M 5.5 5.2 L 5.5 10.5 L 10.8 10.5"
        case "folder":
            return "M 3.2 6.2 L 9.8 6.2 L 11.8 8.4 L 20.8 8.4 L 20.8 18.2 L 3.2 18.2 Z"
        case "link":
            return "M 9.8 14.2 L 14.2 9.8 M 8.5 11.5 L 5.4 14.6 A 3.4 3.4 0 0 0 10.2 19.4 L 13.3 16.3 M 10.7 7.7 L 13.8 4.6 A 3.4 3.4 0 0 1 18.6 9.4 L 15.5 12.5"
        case "layers":
            return "M 12 3.8 L 20.5 8.5 L 12 13.2 L 3.5 8.5 Z M 3.5 12.5 L 12 17.2 L 20.5 12.5 M 3.5 16.5 L 12 21.2 L 20.5 16.5"
        case "film":
            return "M 4 5.2 L 20 5.2 L 20 18.8 L 4 18.8 Z M 8 5.2 L 8 18.8 M 16 5.2 L 16 18.8 M 4 9.7 L 8 9.7 M 16 9.7 L 20 9.7 M 4 14.3 L 8 14.3 M 16 14.3 L 20 14.3"
        case "minimize":
            return "M 6 12 L 18 12"
        case "maximize":
            return "M 6.5 6.5 L 17.5 6.5 L 17.5 17.5 L 6.5 17.5 Z"
        case "restore":
            return "M 5.5 8.5 L 15.5 8.5 L 15.5 18.5 L 5.5 18.5 Z M 8.5 8.5 L 8.5 5.5 L 18.5 5.5 L 18.5 15.5 L 15.5 15.5"
        case "close":
            return "M 6.5 6.5 L 17.5 17.5 M 17.5 6.5 L 6.5 17.5"
        case "chevron":
            return "M 7 9.8 L 12 14.8 L 17 9.8"
        case "arrow":
            return "M 5.5 12 L 18.5 12 M 13 6.5 L 18.5 12 L 13 17.5"
        case "fullscreen":
            return "M 9 4.5 L 4.5 4.5 L 4.5 9 M 15 4.5 L 19.5 4.5 L 19.5 9 M 4.5 15 L 4.5 19.5 L 9 19.5 M 19.5 15 L 19.5 19.5 L 15 19.5"
        case "exitFull":
            return "M 4.5 9 L 9 9 L 9 4.5 M 15 4.5 L 15 9 L 19.5 9 M 9 19.5 L 9 15 L 4.5 15 M 19.5 15 L 15 15 L 15 19.5"
        case "volume":
            return "M 4 9.5 L 7.8 9.5 L 12.2 5.5 L 12.2 18.5 L 7.8 14.5 L 4 14.5 Z M 15.4 9.2 A 4.2 4.2 0 0 1 15.4 14.8 M 18 6.8 A 7.4 7.4 0 0 1 18 17.2"
        case "mute":
            return "M 4 9.5 L 7.8 9.5 L 12.2 5.5 L 12.2 18.5 L 7.8 14.5 L 4 14.5 Z M 15.8 9.2 L 20.8 14.2 M 20.8 9.2 L 15.8 14.2"
        case "check":
            return "M 5.5 12.2 L 10.2 16.8 L 18.8 7.4"
        case "captions":
            return "M 3.5 6.2 L 20.5 6.2 L 20.5 17.8 L 3.5 17.8 Z M 7 11 L 12 11 M 14.8 11 L 17 11 M 7 14.2 L 9.5 14.2 M 12.2 14.2 L 17 14.2"
        case "download":
            return "M 12 4.5 L 12 15.2 M 7.5 11 L 12 15.5 L 16.5 11 M 5 18.8 L 19 18.8"
        case "star":
            return "M 12 3.8 L 14.5 9 L 20.2 9.8 L 16.1 13.8 L 17.1 19.5 L 12 16.8 L 6.9 19.5 L 7.9 13.8 L 3.8 9.8 L 9.5 9 Z"
        case "starFill":
            return "M 12 3.6 L 14.6 8.9 L 20.4 9.7 L 16.2 13.8 L 17.2 19.6 L 12 16.8 L 6.8 19.6 L 7.8 13.8 L 3.6 9.7 L 9.4 8.9 Z"
        case "pip":
            return "M 3.5 5.5 L 20.5 5.5 L 20.5 18.5 L 3.5 18.5 Z M 12.2 11.5 L 19 11.5 L 19 17 L 12.2 17 Z"
        case "cast":
            return "M 3.5 8.2 L 3.5 5.5 L 20.5 5.5 L 20.5 18.5 L 14.5 18.5 M 3.5 18.5 L 3.6 18.5 M 3.5 14.8 A 3.7 3.7 0 0 1 7.2 18.5 M 3.5 11.2 A 7.3 7.3 0 0 1 10.8 18.5"
        case "next":
            return "M 5.5 5.8 L 15.2 12 L 5.5 18.2 Z M 16.2 5.8 L 18.6 5.8 L 18.6 18.2 L 16.2 18.2 Z"
        case "prev":
            return "M 18.5 5.8 L 8.8 12 L 18.5 18.2 Z M 5.4 5.8 L 7.8 5.8 L 7.8 18.2 L 5.4 18.2 Z"
        case "aspect":
            return "M 3.5 5.5 L 20.5 5.5 L 20.5 18.5 L 3.5 18.5 Z M 7 10.5 L 7 8 L 9.8 8 M 17 13.5 L 17 16 L 14.2 16"
        case "list":
            return "M 5 7.5 L 19 7.5 M 5 12 L 19 12 M 5 16.5 L 19 16.5"
        default:
            return ""
        }
    }

    Shape {
        anchors.fill: parent
        preferredRendererType: Shape.CurveRenderer
        visible: glyph.svgPath.length > 0
        transform: Scale {
            xScale: glyph.width / 24
            yScale: glyph.height / 24
        }

        ShapePath {
            strokeColor: glyph.filledIcon ? "transparent" : glyph.ink
            fillColor: glyph.filledIcon ? glyph.ink : "transparent"
            strokeWidth: glyph.filledIcon ? 0 : 1.75
            capStyle: ShapePath.RoundCap
            joinStyle: ShapePath.RoundJoin
            PathSvg { path: glyph.svgPath }
        }
    }
}
