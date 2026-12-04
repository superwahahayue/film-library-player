import QtQuick
import QtQuick.Shapes

Item {
    id: ring
    property bool running: true
    property color ink: Theme.accent
    property real stroke: 2.2
    property real angle: -90
    readonly property real cx: width / 2
    readonly property real cy: height / 2
    readonly property real radius: Math.max(2, Math.min(width, height) / 2 - stroke)
    implicitWidth: 20
    implicitHeight: 20
    visible: running

    NumberAnimation on angle {
        from: -90
        to: 270
        duration: 820
        loops: Animation.Infinite
        running: ring.running && ring.visible
    }

    Shape {
        anchors.fill: parent
        preferredRendererType: Shape.CurveRenderer

        ShapePath {
            strokeColor: "#24ffffff"
            fillColor: "transparent"
            strokeWidth: ring.stroke
            PathAngleArc { centerX: ring.cx; centerY: ring.cy; radiusX: ring.radius; radiusY: ring.radius; startAngle: 0; sweepAngle: 360 }
        }

        ShapePath {
            strokeColor: ring.ink
            fillColor: "transparent"
            strokeWidth: ring.stroke
            capStyle: ShapePath.RoundCap
            PathAngleArc { centerX: ring.cx; centerY: ring.cy; radiusX: ring.radius; radiusY: ring.radius; startAngle: ring.angle; sweepAngle: 105 }
        }
    }
}
