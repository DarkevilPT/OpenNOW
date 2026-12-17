pragma ComponentBehavior: Bound

import QtQuick
import OpenNOW

// Cloud title details for Xbox. Reads only the core's catalog answer: no web
// content is embedded, so the description and metadata stay native text.
Item {
    id: root
    objectName: "desktopXboxDetail"
    property var xbox: null
    signal playRequested(string productId)
    signal settingsRequested()

    readonly property var title: xbox ? xbox.selectedTitle : null
    readonly property bool opened: title !== null
    visible: opened
    opacity: opened ? 1 : 0
    Behavior on opacity { NumberAnimation { duration: DesktopTokens.motionDuration } }

    Keys.onPressed: event => {
        if (event.key === Qt.Key_Escape) {
            root.close()
            event.accepted = true
        }
    }

    function close() {
        if (xbox)
            xbox.closeTitle()
    }

    Rectangle {
        anchors.fill: parent
        color: "#B3000000"
        MouseArea { anchors.fill: parent; onClicked: root.close() }
    }

    Rectangle {
        id: card
        anchors.centerIn: parent
        width: Math.min(DesktopTokens.px(720), parent.width - DesktopTokens.px(80))
        height: Math.min(parent.height - DesktopTokens.px(80),
            content.implicitHeight + DesktopTokens.px(210))
        radius: DesktopTokens.px(18)
        color: DesktopTokens.panel
        clip: true
        border.width: 1
        border.color: "#26FFFFFF"

        RoundedArtwork {
            id: hero
            anchors.left: parent.left
            anchors.right: parent.right
            anchors.top: parent.top
            height: DesktopTokens.px(210)
            artwork: String(root.title && root.title.art && (root.title.art.hero || root.title.art.poster) || "")
            fallbackTitle: String(root.title && root.title.title || "")
            fallbackColor: Theme.cartXbox
            cornerRadius: 0
            scrimStart: 0.4
        }
        Rectangle {
            anchors.fill: hero
            gradient: Gradient {
                orientation: Gradient.Vertical
                GradientStop { position: 0.3; color: "#00000000" }
                GradientStop { position: 1; color: "#F2101722" }
            }
        }

        DesktopButton {
            anchors.right: parent.right
            anchors.top: parent.top
            anchors.margins: DesktopTokens.px(14)
            width: DesktopTokens.px(30)
            height: DesktopTokens.px(30)
            cornerRadius: DesktopTokens.px(15)
            text: "✕"
            onClicked: root.close()
        }

        Flickable {
            anchors.left: parent.left
            anchors.right: parent.right
            anchors.top: parent.top
            anchors.topMargin: DesktopTokens.px(150)
            anchors.bottom: parent.bottom
            contentHeight: content.height + DesktopTokens.px(28)
            clip: true
            boundsBehavior: Flickable.StopAtBounds

            Column {
                id: content
                x: DesktopTokens.px(24)
                width: parent.width - DesktopTokens.px(48)
                spacing: DesktopTokens.px(10)

                Text {
                    width: parent.width
                    text: String(root.title && root.title.title || "")
                    color: DesktopTokens.text
                    elide: Text.ElideRight
                    font.family: DesktopTokens.displayFont
                    font.pixelSize: DesktopTokens.px(30)
                    font.weight: Font.Black
                    font.letterSpacing: -0.5
                }

                Text {
                    width: parent.width
                    text: {
                        if (!root.title)
                            return ""
                        const parts = []
                        if (root.title.publisher)
                            parts.push(String(root.title.publisher))
                        const categories = root.title.categories || []
                        if (categories.length > 0)
                            parts.push(String(categories[0]))
                        if (root.title.contentRating)
                            parts.push(String(root.title.contentRating))
                        if (root.title.releaseDate)
                            parts.push(String(root.title.releaseDate).slice(0, 4))
                        return parts.join(" · ")
                    }
                    color: DesktopTokens.textMuted
                    elide: Text.ElideRight
                    font.family: DesktopTokens.monoFont
                    font.pixelSize: DesktopTokens.captionSize
                }

                Row {
                    spacing: DesktopTokens.px(8)
                    Repeater {
                        model: {
                            const inputs = root.title && root.title.input || []
                            const labels = {controller: qsTr("Controller"), mkb: qsTr("Keyboard + mouse"), touch: qsTr("Touch")}
                            return inputs.map(key => ({key: key, label: labels[key] || String(key)}))
                        }
                        Rectangle {
                            required property var modelData
                            width: badge.implicitWidth + DesktopTokens.px(16)
                            height: DesktopTokens.px(22)
                            radius: DesktopTokens.px(11)
                            color: "#14FFFFFF"
                            border.width: 1
                            border.color: DesktopTokens.seam
                            Text {
                                id: badge
                                anchors.centerIn: parent
                                text: String(parent.modelData.label)
                                color: DesktopTokens.textBody
                                font.family: DesktopTokens.monoFont
                                font.pixelSize: DesktopTokens.microSize
                                font.weight: Font.DemiBold
                            }
                        }
                    }
                }

                Row {
                    spacing: DesktopTokens.px(10)
                    DesktopButton {
                        primary: true
                        glyph: "desktop-play.svg"
                        glyphSize: DesktopTokens.px(11)
                        text: qsTr("Play")
                        enabled: root.title && root.title.productId
                        onClicked: root.playRequested(String(root.title.productId))
                    }
                    DesktopButton {
                        text: qsTr("Player settings")
                        onClicked: root.settingsRequested()
                    }
                }

                Text {
                    width: parent.width
                    visible: String(root.xbox && root.xbox.detailError || "") !== ""
                    text: String(root.xbox && root.xbox.detailError || "")
                    color: DesktopTokens.danger
                    wrapMode: Text.Wrap
                    font.family: DesktopTokens.bodyFont
                    font.pixelSize: DesktopTokens.captionSize
                }

                Text {
                    width: parent.width
                    text: String(root.title && (root.title.description || root.title.shortDescription) || "")
                    color: DesktopTokens.textBody
                    wrapMode: Text.Wrap
                    lineHeight: 1.35
                    font.family: DesktopTokens.bodyFont
                    font.pixelSize: DesktopTokens.bodySize
                }
            }
        }
    }
}
