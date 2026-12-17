pragma ComponentBehavior: Bound

import QtQuick
import QtQuick.Controls
import OpenNOW

// Player settings for Xbox Cloud Gaming.
//
// Catalog and account choices apply immediately. Stream quality is stored by
// the core and handed to the in-app player through its launch descriptor, so
// the same values drive the embedded surface and any future native client.
Item {
    id: root
    objectName: "desktopXboxSettingsSheet"
    property var xbox: null
    property bool opened: false

    visible: opened
    opacity: opened ? 1 : 0
    Behavior on opacity { NumberAnimation { duration: DesktopTokens.motionDuration } }
    Keys.onPressed: event => {
        if (event.key === Qt.Key_Escape) {
            root.close()
            event.accepted = true
        }
    }

    function open() {
        opened = true
        if (xbox)
            xbox.loadSettings()
        forceActiveFocus()
    }
    function close() {
        opened = false
    }

    function setting(key, fallback) {
        if (!xbox || !xbox.settings)
            return fallback
        const value = xbox.settings[key]
        return value === undefined || value === null ? fallback : value
    }

    Rectangle {
        anchors.fill: parent
        color: "#B3000000"
        MouseArea { anchors.fill: parent; onClicked: root.close() }
    }

    Rectangle {
        anchors.right: parent.right
        anchors.top: parent.top
        anchors.bottom: parent.bottom
        width: Math.min(DesktopTokens.px(420), parent.width - DesktopTokens.px(80))
        color: DesktopTokens.panel
        Rectangle { anchors.left: parent.left; width: 1; height: parent.height; color: DesktopTokens.seam }

        Flickable {
            anchors.fill: parent
            contentHeight: column.height + DesktopTokens.px(48)
            clip: true
            boundsBehavior: Flickable.StopAtBounds

            Column {
                id: column
                x: DesktopTokens.px(24)
                y: DesktopTokens.px(24)
                width: parent.width - DesktopTokens.px(48)
                spacing: DesktopTokens.px(16)

                Text {
                    text: qsTr("Xbox player settings")
                    color: DesktopTokens.text
                    font.family: DesktopTokens.displayFont
                    font.pixelSize: DesktopTokens.headingSize
                    font.weight: Font.Black
                }

                component FieldLabel: Text {
                    width: parent.width
                    color: DesktopTokens.textMuted
                    font.family: DesktopTokens.monoFont
                    font.pixelSize: DesktopTokens.microSize
                    font.letterSpacing: 1.1
                    font.weight: Font.Bold
                }

                component TextFieldRow: Column {
                    id: field
                    required property string label
                    required property string value
                    signal edited(string value)
                    width: parent.width
                    spacing: DesktopTokens.px(6)
                    FieldLabel { text: field.label }
                    TextField {
                        width: parent.width
                        height: DesktopTokens.controlHeight
                        text: field.value
                        color: DesktopTokens.text
                        font.family: DesktopTokens.bodyFont
                        font.pixelSize: DesktopTokens.bodySize
                        selectByMouse: true
                        onEditingFinished: field.edited(text)
                        background: Rectangle {
                            radius: DesktopTokens.px(10)
                            color: "#14FFFFFF"
                            border.width: 1
                            border.color: DesktopTokens.seam
                        }
                    }
                }

                component ChoiceRow: Column {
                    id: choice
                    required property string label
                    required property var options
                    required property string value
                    signal picked(string value)
                    width: parent.width
                    spacing: DesktopTokens.px(6)
                    FieldLabel { text: choice.label }
                    Flow {
                        width: parent.width
                        spacing: DesktopTokens.px(6)
                        Repeater {
                            model: choice.options
                            Button {
                                id: optionButton
                                required property var modelData
                                readonly property bool selected: String(optionButton.modelData.value) === choice.value
                                height: DesktopTokens.px(30)
                                leftPadding: DesktopTokens.px(12)
                                rightPadding: DesktopTokens.px(12)
                                focusPolicy: Qt.StrongFocus
                                background: Rectangle {
                                    radius: DesktopTokens.px(15)
                                    color: optionButton.selected ? "#FFFFFFFF" : "#0FFFFFFF"
                                    border.width: 1
                                    border.color: optionButton.selected ? "transparent" : DesktopTokens.seam
                                }
                                contentItem: Text {
                                    text: String(optionButton.modelData.label)
                                    color: optionButton.selected ? "#0B0F16" : DesktopTokens.textBody
                                    font.family: DesktopTokens.bodyFont
                                    font.pixelSize: DesktopTokens.captionSize
                                    font.weight: Font.DemiBold
                                    horizontalAlignment: Text.AlignHCenter
                                    verticalAlignment: Text.AlignVCenter
                                }
                                onClicked: choice.picked(String(modelData.value))
                            }
                        }
                    }
                }

                component ToggleRow: Row {
                    id: toggle
                    required property string label
                    required property bool value
                    signal toggled(bool value)
                    width: parent.width
                    spacing: DesktopTokens.px(12)
                    Text {
                        width: toggle.width - control.width - DesktopTokens.px(12)
                        text: toggle.label
                        color: DesktopTokens.textBody
                        wrapMode: Text.Wrap
                        font.family: DesktopTokens.bodyFont
                        font.pixelSize: DesktopTokens.captionSize
                    }
                    Switch {
                        id: control
                        checked: toggle.value
                        onToggled: toggle.toggled(checked)
                    }
                }

                FieldLabel { text: qsTr("CATALOG") }
                TextFieldRow {
                    label: qsTr("Market (two-letter code)")
                    value: String(root.setting("market", "US"))
                    onEdited: value => root.xbox.updateSetting("market", value)
                }
                TextFieldRow {
                    label: qsTr("Language")
                    value: String(root.setting("language", "en-US"))
                    onEdited: value => root.xbox.updateSetting("language", value)
                }

                FieldLabel { text: qsTr("PLAYER") }
                Text {
                    width: parent.width
                    text: qsTr("Games open in the Xbox web player. Sign in once there and the session is remembered.")
                    color: DesktopTokens.textFaint
                    wrapMode: Text.Wrap
                    font.family: DesktopTokens.bodyFont
                    font.pixelSize: DesktopTokens.smallSize
                }
                ToggleRow {
                    label: qsTr("Open the player fullscreen")
                    value: root.setting("fullscreen", true) === true
                    onToggled: value => root.xbox.updateSetting("fullscreen", value)
                }
                ToggleRow {
                    label: qsTr("Send Back as the Xbox guide button")
                    value: root.setting("guideButtonRemap", true) === true
                    onToggled: value => root.xbox.updateSetting("guideButtonRemap", value)
                }

                FieldLabel { text: qsTr("STREAM QUALITY") }
                Text {
                    width: parent.width
                    text: qsTr("Applied by the in-app player when it starts the session.")
                    color: DesktopTokens.textFaint
                    wrapMode: Text.Wrap
                    font.family: DesktopTokens.bodyFont
                    font.pixelSize: DesktopTokens.smallSize
                }
                ChoiceRow {
                    label: qsTr("Resolution")
                    value: String(root.setting("resolution", "auto"))
                    options: [
                        {value: "auto", label: qsTr("Auto")},
                        {value: "720p", label: "720p"},
                        {value: "1080p", label: "1080p"},
                        {value: "1080p-hq", label: qsTr("1080p HQ")}
                    ]
                    onPicked: value => root.xbox.updateSetting("resolution", value)
                }
                ChoiceRow {
                    label: qsTr("Frame rate")
                    value: String(root.setting("maxFps", 0))
                    options: [
                        {value: "0", label: qsTr("Auto")},
                        {value: "30", label: "30"},
                        {value: "60", label: "60"},
                        {value: "120", label: "120"}
                    ]
                    onPicked: value => root.xbox.updateSetting("maxFps", Number(value))
                }
                ChoiceRow {
                    label: qsTr("Maximum bitrate")
                    value: String(root.setting("maxBitrateMbps", 0))
                    options: [
                        {value: "0", label: qsTr("Auto")},
                        {value: "10", label: "10 Mb/s"},
                        {value: "20", label: "20 Mb/s"},
                        {value: "40", label: "40 Mb/s"},
                        {value: "80", label: "80 Mb/s"}
                    ]
                    onPicked: value => root.xbox.updateSetting("maxBitrateMbps", Number(value))
                }
                ChoiceRow {
                    label: qsTr("Codec profile")
                    value: String(root.setting("codecProfile", "default"))
                    options: [
                        {value: "default", label: qsTr("Default")},
                        {value: "low", label: qsTr("Low")},
                        {value: "normal", label: qsTr("Normal")},
                        {value: "high", label: qsTr("High")}
                    ]
                    onPicked: value => root.xbox.updateSetting("codecProfile", value)
                }
                ToggleRow {
                    label: qsTr("Prevent resolution drops")
                    value: root.setting("preventResolutionDrops", true) === true
                    onToggled: value => root.xbox.updateSetting("preventResolutionDrops", value)
                }
                ToggleRow {
                    label: qsTr("Prefer IPv6 to the streaming service")
                    value: root.setting("preferIpv6", false) === true
                    onToggled: value => root.xbox.updateSetting("preferIpv6", value)
                }

                Text {
                    width: parent.width
                    visible: String(root.xbox && root.xbox.settingsError || "") !== ""
                    text: String(root.xbox && root.xbox.settingsError || "")
                    color: DesktopTokens.danger
                    wrapMode: Text.Wrap
                    font.family: DesktopTokens.bodyFont
                    font.pixelSize: DesktopTokens.captionSize
                }

                DesktopButton {
                    text: qsTr("Close")
                    onClicked: root.close()
                }
            }
        }
    }
}
