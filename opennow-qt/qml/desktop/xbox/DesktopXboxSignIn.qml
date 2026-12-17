pragma ComponentBehavior: Bound

import QtQuick
import OpenNOW

// Microsoft device sign-in for Xbox, presented the same way as the GeForce NOW
// device flow: a short code, one URL, no password inside OpenNOW.
Item {
    id: root
    objectName: "desktopXboxSignIn"
    property var xbox: null
    property bool opened: false

    visible: opened
    opacity: opened ? 1 : 0
    Behavior on opacity { NumberAnimation { duration: DesktopTokens.motionDuration } }

    function open() {
        opened = true
        if (xbox && !xbox.signedIn)
            xbox.startSignIn()
        forceActiveFocus()
    }

    function close() {
        opened = false
        if (xbox && xbox.signInState === "pending")
            xbox.cancelSignIn()
    }

    Keys.onPressed: event => {
        if (event.key === Qt.Key_Escape) {
            root.close()
            event.accepted = true
        }
    }

    Rectangle {
        anchors.fill: parent
        color: "#B3000000"
        MouseArea { anchors.fill: parent; onClicked: root.close() }
    }

    Rectangle {
        id: card
        anchors.centerIn: parent
        width: Math.min(DesktopTokens.px(480), parent.width - DesktopTokens.px(80))
        height: content.implicitHeight + DesktopTokens.px(56)
        radius: DesktopTokens.px(16)
        color: DesktopTokens.panel
        border.width: 1
        border.color: "#26FFFFFF"

        Column {
            id: content
            anchors.left: parent.left
            anchors.right: parent.right
            anchors.verticalCenter: parent.verticalCenter
            anchors.margins: DesktopTokens.px(28)
            spacing: DesktopTokens.px(14)

            Text {
                text: qsTr("Xbox account")
                color: DesktopTokens.text
                font.family: DesktopTokens.displayFont
                font.pixelSize: DesktopTokens.headingSize
                font.weight: Font.Black
            }

            Text {
                width: parent.width
                visible: !root.xbox || !root.xbox.signedIn
                text: qsTr("Enter this code at microsoft.com/link to connect your Xbox profile. OpenNOW never sees your password.")
                color: DesktopTokens.textBody
                wrapMode: Text.Wrap
                font.family: DesktopTokens.bodyFont
                font.pixelSize: DesktopTokens.bodySize
            }

            Rectangle {
                width: parent.width
                height: DesktopTokens.px(72)
                radius: DesktopTokens.px(12)
                color: "#14FFFFFF"
                border.width: 1
                border.color: DesktopTokens.seam
                visible: !root.xbox || !root.xbox.signedIn
                Text {
                    anchors.centerIn: parent
                    text: root.xbox && root.xbox.signIn && root.xbox.signIn.userCode
                        ? String(root.xbox.signIn.userCode)
                        : root.xbox && root.xbox.signInState === "starting" ? qsTr("Requesting a code…")
                        : "—"
                    color: DesktopTokens.text
                    font.family: DesktopTokens.monoFont
                    font.pixelSize: DesktopTokens.px(28)
                    font.weight: Font.Bold
                    font.letterSpacing: 4
                }
            }

            Text {
                width: parent.width
                visible: String(root.xbox && root.xbox.signInError || "") !== ""
                text: String(root.xbox && root.xbox.signInError || "")
                color: DesktopTokens.danger
                wrapMode: Text.Wrap
                font.family: DesktopTokens.bodyFont
                font.pixelSize: DesktopTokens.captionSize
            }

            Row {
                spacing: DesktopTokens.px(10)
                visible: !root.xbox || !root.xbox.signedIn

                DesktopButton {
                    primary: true
                    text: qsTr("Open microsoft.com/link")
                    onClicked: AppController.openExternalUrl(
                        String(root.xbox && root.xbox.signIn && root.xbox.signIn.verificationUri
                            || "https://www.microsoft.com/link"))
                }
                DesktopButton {
                    text: root.xbox && root.xbox.signInState === "pending" ? qsTr("Waiting…") : qsTr("Cancel")
                    onClicked: root.close()
                }
            }

            // Signed-in summary.
            Row {
                spacing: DesktopTokens.px(12)
                visible: Boolean(root.xbox && root.xbox.signedIn)
                Rectangle {
                    width: DesktopTokens.px(56)
                    height: DesktopTokens.px(56)
                    radius: DesktopTokens.px(28)
                    color: "#1FFFFFFF"
                    RoundedArtwork {
                        anchors.fill: parent
                        artwork: String(root.xbox && root.xbox.account && root.xbox.account.gamerpic || "")
                        fallbackTitle: String(root.xbox && root.xbox.account && root.xbox.account.gamertag || "")
                        fallbackColor: Theme.cartXbox
                        cornerRadius: DesktopTokens.px(28)
                    }
                }
                Column {
                    anchors.verticalCenter: parent.verticalCenter
                    Text {
                        text: String(root.xbox && root.xbox.account && root.xbox.account.gamertag || "")
                        color: DesktopTokens.text
                        font.family: DesktopTokens.bodyFont
                        font.pixelSize: DesktopTokens.bodySize
                        font.weight: Font.Bold
                    }
                    Text {
                        text: qsTr("%1 G · %2")
                            .arg(String(root.xbox && root.xbox.account && root.xbox.account.gamerscore || "0"))
                            .arg(String(root.xbox && root.xbox.account && root.xbox.account.accountTier || ""))
                        color: DesktopTokens.textMuted
                        font.family: DesktopTokens.monoFont
                        font.pixelSize: DesktopTokens.captionSize
                    }
                }
            }

            Row {
                spacing: DesktopTokens.px(10)
                visible: Boolean(root.xbox && root.xbox.signedIn)
                DesktopButton {
                    text: qsTr("Sign out")
                    danger: true
                    onClicked: {
                        root.xbox.signOut()
                        root.close()
                    }
                }
                DesktopButton {
                    text: qsTr("Close")
                    onClicked: root.close()
                }
            }
        }
    }
}
