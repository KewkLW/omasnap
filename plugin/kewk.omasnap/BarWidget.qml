import QtQuick
import QtQuick.Layouts
import qs.Commons
import qs.Commons as Commons
import qs.Ui

BarWidget {
  id: root
  moduleName: "kewk.omasnap"
  implicitWidth: button.implicitWidth
  implicitHeight: button.implicitHeight

  property string hostUrl: "http://192.168.1.109:8081"
  property bool popupOpen: false
  property bool online: false
  property bool serialConnected: false
  property int nozzleTemp: 0
  property int nozzleTarget: 0
  property int bedTemp: 0
  property int bedTarget: 0
  property real posX: 0
  property real posY: 0
  property real posZ: 0
  property string printState: "IDLE"
  property real printPercent: 0
  property int activeTab: 0
  property real jogStep: 1.0
  property string lastAction: "Ready"

  function close() { popupOpen = false }

  function sanitize(s) {
    return String(s === undefined || s === null ? "" : s).replace(/[<>]/g, "").slice(0, 120)
  }

  function pollStatus() {
    var xhr = new XMLHttpRequest()
    xhr.open("GET", root.hostUrl + "/status")
    xhr.timeout = 2000
    xhr.onreadystatechange = function() {
      if (xhr.readyState !== XMLHttpRequest.DONE) return
      if (xhr.status === 200 && xhr.responseText.length < 4096) {
        try {
          var d = JSON.parse(xhr.responseText)
          root.online = true
          root.serialConnected = !!d.connected
          root.nozzleTemp = Number(d.nozzle) || 0
          root.nozzleTarget = Number(d.nozzleTarget) || 0
          root.bedTemp = Number(d.bed) || 0
          root.bedTarget = Number(d.bedTarget) || 0
          root.posX = Number(d.x) || 0
          root.posY = Number(d.y) || 0
          root.posZ = Number(d.z) || 0
          root.printState = sanitize(d.printState || "IDLE")
          root.printPercent = Number(d.printPercent) || 0
        } catch (e) {
          root.online = false
        }
      } else {
        root.online = false
        root.serialConnected = false
      }
    }
    xhr.send()
  }

  function sendGcode(gcode, label) {
    var xhr = new XMLHttpRequest()
    xhr.open("POST", root.hostUrl + "/gcode")
    xhr.timeout = 3000
    xhr.onreadystatechange = function() {
      if (xhr.readyState !== XMLHttpRequest.DONE) return
      if (xhr.status === 200) {
        root.lastAction = sanitize("Sent: " + label)
        root.pollStatus()
      } else {
        root.lastAction = sanitize("Failed: " + label)
      }
    }
    xhr.send(gcode)
  }

  function jog(axis, delta) {
    var cmd = "G91\nG0 " + axis + delta.toFixed(2) + " F1800\nG90"
    sendGcode(cmd, axis + (delta >= 0 ? "+" : "") + delta.toFixed(1) + "mm")
  }

  function syncTheme() {
    root.bar.run("/home/kewk/Work/omarchy-snapmaker-screen/bin/omasnap-deploy theme")
    root.lastAction = "Synced desktop theme -> faceplate"
  }

  function currentGoalText() {
    if (root.printState === "IDLE") {
      if (root.bedTarget > 0 && root.bedTemp < root.bedTarget - 2)
        return "HEATING BED: " + root.bedTemp + "° / " + root.bedTarget + "°C"
      if (root.nozzleTarget > 0 && root.nozzleTemp < root.nozzleTarget - 3)
        return "HEATING NOZZLE: " + root.nozzleTemp + "° / " + root.nozzleTarget + "°C"
      return "IDLE · READY"
    }
    if (root.printState === "PAUSED") return "PAUSED · " + Math.round(root.printPercent) + "%"
    if (root.bedTarget > 0 && root.bedTemp < root.bedTarget - 2) {
      var bp = Math.min(100, Math.max(0, Math.round((root.bedTemp / root.bedTarget) * 100)))
      return "HEATING BED: " + root.bedTemp + "° / " + root.bedTarget + "°C (" + bp + "%)"
    }
    if (root.nozzleTarget > 0 && root.nozzleTemp < root.nozzleTarget - 3) {
      var np = Math.min(100, Math.max(0, Math.round((root.nozzleTemp / root.nozzleTarget) * 100)))
      return "HEATING NOZZLE: " + root.nozzleTemp + "° / " + root.nozzleTarget + "°C (" + np + "%)"
    }
    return "PRINTING: " + root.printPercent.toFixed(1) + "%"
  }

  function currentGoalProgress() {
    if (root.bedTarget > 0 && root.bedTemp < root.bedTarget - 2)
      return Math.min(1.0, Math.max(0.0, root.bedTemp / root.bedTarget))
    if (root.nozzleTarget > 0 && root.nozzleTemp < root.nozzleTarget - 3)
      return Math.min(1.0, Math.max(0.0, root.nozzleTemp / root.nozzleTarget))
    if (root.printState !== "IDLE")
      return Math.min(1.0, Math.max(0.0, root.printPercent / 100.0))
    return 0.0
  }

  Component.onCompleted: pollStatus()

  Timer {
    id: pollTimer
    interval: root.popupOpen ? 1500 : 5000
    running: true
    repeat: true
    onTriggered: root.pollStatus()
  }

  Translations { id: strings; directory: Qt.resolvedUrl("i18n") }

  WidgetButton {
    id: button
    anchors.fill: parent
    bar: root.bar
    text: root.online
      ? (root.printState !== "IDLE"
          ? ("󰐫 " + root.nozzleTemp + "°/" + root.bedTemp + "° · " + Math.round(root.printPercent) + "%")
          : ("󰐫 " + root.nozzleTemp + "°/" + root.bedTemp + "°"))
      : "󰐫 OFF"
    active: root.nozzleTarget > 0 || root.bedTarget > 0
    tooltipText: root.online
      ? ("OmaSnap A350 · Nozzle " + root.nozzleTemp + "°C / Bed " + root.bedTemp + "°C")
      : strings.t("tooltip")
    onPressed: function(mouseButton) {
      if (mouseButton === Qt.RightButton) {
        root.syncTheme()
      } else {
        root.popupOpen = !root.popupOpen
        if (root.popupOpen) root.pollStatus()
      }
    }
  }

  component SnapBtn: Rectangle {
    property string label: ""
    property bool accentStyle: false
    property bool dangerStyle: false
    signal clicked()

    height: Style.space(30)
    radius: Style.space(6)
    color: mouse.pressed
      ? Commons.Color.menu.selectedBackground
      : (dangerStyle ? Qt.alpha(Commons.Color.urgent, 0.25) : (accentStyle ? Commons.Color.menu.selectedBackground : Qt.alpha(Commons.Color.popups.text, 0.05)))
    border.width: 1
    border.color: dangerStyle
      ? Commons.Color.urgent
      : (accentStyle ? Commons.Color.accent : Qt.alpha(Commons.Color.popups.border, 0.45))

    Text {
      anchors.centerIn: parent
      textFormat: Text.PlainText
      text: parent.label
      color: Commons.Color.popups.text
      font.family: Style.font.family
      font.pixelSize: Style.font.caption
      font.bold: true
    }

    MouseArea {
      id: mouse
      anchors.fill: parent
      cursorShape: Qt.PointingHandCursor
      onClicked: parent.clicked()
    }
  }

  PopupCard {
    id: popup
    anchorItem: root
    bar: root.bar
    owner: root
    open: root.popupOpen
    contentWidth: popup.fittedContentWidth(Style.space(300))
    contentHeight: popup.fittedContentHeight(column.implicitHeight)

    Column {
      id: column
      width: parent.width
      spacing: Style.space(8)

      // Top Omarchy Faceplate Header
      RowLayout {
        width: parent.width
        Text {
          textFormat: Text.PlainText
          text: "⊞  " + strings.t("title")
          color: Commons.Color.accent
          font.family: Style.font.family
          font.pixelSize: Style.font.subtitle
          font.bold: true
          Layout.fillWidth: true
        }
        Text {
          textFormat: Text.PlainText
          text: root.online ? (root.serialConnected ? "SERIAL LIVE" : "NO SERIAL") : "OFFLINE"
          color: root.serialConnected ? Commons.Color.accent : Commons.Color.muted
          font.family: Style.font.family
          font.pixelSize: Style.font.caption
          font.bold: true
        }
      }

      // Workspace pills row (PRINT · CTRL · MACRO)
      RowLayout {
        width: parent.width
        spacing: Style.space(6)
        SnapBtn {
          Layout.fillWidth: true
          label: "PRINT"
          accentStyle: root.activeTab === 0
          onClicked: root.activeTab = 0
        }
        SnapBtn {
          Layout.fillWidth: true
          label: "CTRL"
          accentStyle: root.activeTab === 1
          onClicked: root.activeTab = 1
        }
        SnapBtn {
          Layout.fillWidth: true
          label: "G-CODE"
          accentStyle: root.activeTab === 2
          onClicked: root.activeTab = 2
        }
      }

      // TAB 0: PRINT DASHBOARD
      Column {
        width: parent.width
        spacing: Style.space(8)
        visible: root.activeTab === 0

        RowLayout {
          width: parent.width
          spacing: Style.space(8)

          Rectangle {
            Layout.fillWidth: true
            height: Style.space(68)
            radius: Style.space(6)
            color: Qt.alpha(Commons.Color.popups.text, 0.04)
            border.width: 1
            border.color: Qt.alpha(Commons.Color.popups.border, 0.45)
            Column {
              anchors.fill: parent
              anchors.margins: Style.space(8)
              spacing: Style.space(2)
              Text {
                textFormat: Text.PlainText
                text: "NOZZLE"
                color: Commons.Color.muted
                font.family: Style.font.family
                font.pixelSize: Style.font.caption
              }
              Text {
                textFormat: Text.PlainText
                text: root.nozzleTemp + "°C"
                color: Commons.Color.popups.text
                font.family: Style.font.family
                font.pixelSize: Style.font.subtitle
                font.bold: true
              }
              Text {
                textFormat: Text.PlainText
                text: "target " + root.nozzleTarget + "°C"
                color: Commons.Color.accent
                font.family: Style.font.family
                font.pixelSize: Style.font.caption
              }
            }
          }

          Rectangle {
            Layout.fillWidth: true
            height: Style.space(68)
            radius: Style.space(6)
            color: Qt.alpha(Commons.Color.popups.text, 0.04)
            border.width: 1
            border.color: Qt.alpha(Commons.Color.popups.border, 0.45)
            Column {
              anchors.fill: parent
              anchors.margins: Style.space(8)
              spacing: Style.space(2)
              Text {
                textFormat: Text.PlainText
                text: "HEATBED"
                color: Commons.Color.muted
                font.family: Style.font.family
                font.pixelSize: Style.font.caption
              }
              Text {
                textFormat: Text.PlainText
                text: root.bedTemp + "°C"
                color: Commons.Color.popups.text
                font.family: Style.font.family
                font.pixelSize: Style.font.subtitle
                font.bold: true
              }
              Text {
                textFormat: Text.PlainText
                text: "target " + root.bedTarget + "°C"
                color: Commons.Color.accent
                font.family: Style.font.family
                font.pixelSize: Style.font.caption
              }
            }
          }
        }

        // Live Goal & Progress Bar (Heating Bed / Heating Nozzle / Printing %)
        Rectangle {
          width: parent.width
          height: Style.space(42)
          radius: Style.space(6)
          color: Qt.alpha(Commons.Color.popups.text, 0.04)
          border.width: 1
          border.color: root.printState !== "IDLE" ? Commons.Color.accent : Qt.alpha(Commons.Color.popups.border, 0.45)
          visible: root.printState !== "IDLE" || root.bedTarget > 0 || root.nozzleTarget > 0

          Column {
            anchors.fill: parent
            anchors.margins: Style.space(8)
            spacing: Style.space(6)
            Text {
              textFormat: Text.PlainText
              text: root.currentGoalText()
              color: Commons.Color.accent
              font.family: Style.font.family
              font.pixelSize: Style.font.caption
              font.bold: true
            }
            Rectangle {
              width: parent.width
              height: Style.space(6)
              radius: Style.space(3)
              color: Qt.alpha(Commons.Color.popups.text, 0.12)
              Rectangle {
                width: Math.max(Style.space(4), parent.width * root.currentGoalProgress())
                height: parent.height
                radius: parent.radius
                color: Commons.Color.accent
              }
            }
          }
        }

        // Position readout
        Rectangle {
          width: parent.width
          height: Style.space(32)
          radius: Style.space(6)
          color: Qt.alpha(Commons.Color.popups.text, 0.04)
          border.width: 1
          border.color: Qt.alpha(Commons.Color.popups.border, 0.45)
          Text {
            anchors.centerIn: parent
            textFormat: Text.PlainText
            text: "X:" + root.posX.toFixed(1) + "   Y:" + root.posY.toFixed(1) + "   Z:" + root.posZ.toFixed(2)
            color: Commons.Color.popups.text
            font.family: Style.font.family
            font.pixelSize: Style.font.body
            font.bold: true
          }
        }

        RowLayout {
          width: parent.width
          spacing: Style.space(6)
          SnapBtn {
            Layout.fillWidth: true
            label: "PREHEAT PETG"
            accentStyle: true
            onClicked: root.sendGcode("M104 S240\nM140 S75", "Preheat 240/75")
          }
          SnapBtn {
            Layout.fillWidth: true
            label: "COOL / STOP"
            dangerStyle: true
            onClicked: root.sendGcode("M104 S0\nM140 S0\nM106 S0\nM84", "Cool & Off")
          }
        }

        RowLayout {
          width: parent.width
          spacing: Style.space(6)
          SnapBtn {
            Layout.fillWidth: true
            label: "HOME (G28)"
            onClicked: root.sendGcode("G28", "G28 Home")
          }
          SnapBtn {
            Layout.fillWidth: true
            label: "SYNC THEME"
            onClicked: root.syncTheme()
          }
        }
      }

      // TAB 1: JOG & Z-OFFSET
      Column {
        width: parent.width
        spacing: Style.space(6)
        visible: root.activeTab === 1

        RowLayout {
          width: parent.width
          spacing: Style.space(6)
          SnapBtn { Layout.fillWidth: true; label: "0.1mm"; accentStyle: root.jogStep === 0.1; onClicked: root.jogStep = 0.1 }
          SnapBtn { Layout.fillWidth: true; label: "1.0mm"; accentStyle: root.jogStep === 1.0; onClicked: root.jogStep = 1.0 }
          SnapBtn { Layout.fillWidth: true; label: "10mm";  accentStyle: root.jogStep === 10.0; onClicked: root.jogStep = 10.0 }
        }
        RowLayout {
          width: parent.width
          spacing: Style.space(6)
          SnapBtn { Layout.fillWidth: true; label: "Y+";   onClicked: root.jog("Y", root.jogStep) }
          SnapBtn { Layout.fillWidth: true; label: "HOME"; accentStyle: true; onClicked: root.sendGcode("G28", "G28") }
          SnapBtn { Layout.fillWidth: true; label: "Z+";   onClicked: root.jog("Z", root.jogStep) }
        }
        RowLayout {
          width: parent.width
          spacing: Style.space(6)
          SnapBtn { Layout.fillWidth: true; label: "X-";   onClicked: root.jog("X", -root.jogStep) }
          SnapBtn { Layout.fillWidth: true; label: "X+";   onClicked: root.jog("X", root.jogStep) }
          SnapBtn { Layout.fillWidth: true; label: "Z-";   onClicked: root.jog("Z", -root.jogStep) }
        }
        RowLayout {
          width: parent.width
          spacing: Style.space(6)
          SnapBtn { Layout.fillWidth: true; label: "Y-";      onClicked: root.jog("Y", -root.jogStep) }
          SnapBtn { Layout.fillWidth: true; label: "Z -0.05"; accentStyle: true; onClicked: root.sendGcode("G1029 D-0.05\nM500", "Z -0.05") }
          SnapBtn { Layout.fillWidth: true; label: "Z +0.05"; accentStyle: true; onClicked: root.sendGcode("G1029 D0.05\nM500", "Z +0.05") }
        }
      }

      // TAB 2: QUICK G-CODE MACROS
      Column {
        width: parent.width
        spacing: Style.space(6)
        visible: root.activeTab === 2

        RowLayout {
          width: parent.width
          spacing: Style.space(6)
          SnapBtn { Layout.fillWidth: true; label: "M105 TEMPS"; onClicked: root.sendGcode("M105", "M105") }
          SnapBtn { Layout.fillWidth: true; label: "M114 POS";   onClicked: root.sendGcode("M114", "M114") }
        }
        RowLayout {
          width: parent.width
          spacing: Style.space(6)
          SnapBtn { Layout.fillWidth: true; label: "M420 S1 ON"; accentStyle: true; onClicked: root.sendGcode("M420 S1", "M420 S1") }
          SnapBtn { Layout.fillWidth: true; label: "M420 V MESH"; onClicked: root.sendGcode("M420 V", "M420 V") }
        }
        SnapBtn {
          width: parent.width
          label: "DISABLE STEPPERS (M84)"
          onClicked: root.sendGcode("M84", "M84")
        }
      }

      // Bottom status line
      Text {
        width: parent.width
        textFormat: Text.PlainText
        text: root.lastAction + " · 192.168.1.109:8081"
        color: Commons.Color.muted
        font.family: Style.font.family
        font.pixelSize: Style.font.caption
        elide: Text.ElideRight
      }
    }
  }
}
