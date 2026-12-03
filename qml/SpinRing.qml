import QtQuick
import QtQuick.Shapes

Item {
    id: ring
    property bool running: true
    property color ink: Theme.accent
    property real stroke: 2.2
    implicitWidth: 20
    implicitHeight: 20
    visible: running

    Shape {
        anchors.fill: parent
        preferredRendererType: Shape.CurveRenderer
        transform: Scale { xScale: ring.width / 24; yScale: ring.height / 24 }

        ShapePath {
            strokeColor: "#24ffffff"
            fillColor: "transparent"
            strokeWidth: ring.stroke
            PathAngleArc { centerX: 12; centerY: 12; radiusX: 9; radiusY: 9; startAngle: 0; sweepAngle: 360 }
        }
    }

    Shape {
        id: arc
        anchors.fill: parent
        preferredRendererType: Shape.CurveRenderer
        transform: Scale { xScale: ring.width / 24; yScale: ring.height / 24 }

        ShapePath {
            strokeColor: ring.ink
            fillColor: "transparent"
            strokeWidth: ring.stroke
            capStyle: ShapePath.RoundCap
            PathAngleArc { centerX: 12; centerY: 12; radiusX: 9; radiusY: 9; startAngle: -90; sweepAngle: 105 }
        }

        RotationAnimator on rotation {
            from: 0
            to: 360
            duration: 820
            loops: Animation.Infinite
            running: ring.running && ring.visible
        }
    }
}
