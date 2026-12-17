pragma ComponentBehavior: Bound

import QtQuick
import QtQuick.Controls
import OpenNOW

// Xbox Cloud Gaming home for the desktop shell.
//
// The page is the OpenNOW surface for the same cloud catalog the Xbox web
// player shows; playing a title hands the validated play.xbox.com deep link to
// the shell, which opens the player. Nothing here renders Xbox chrome.
FocusScope {
    id: root
    objectName: "desktopXboxScreen"

    property bool active: true
    property string searchText: ""
    signal launchRequested(var launch)
    signal routeRequested(string route)

    anchors.fill: parent
    focus: active
    clip: true
    Accessible.role: Accessible.Pane
    Accessible.name: qsTr("Xbox Cloud Gaming")

    // The shell owns the Xbox state so a sign-in poll or a loaded shelf is not
    // dropped when the user visits another page and comes back.
    readonly property var xbox: ShellStore.xboxOwnerState

    property Connections launchConnections: Connections {
        target: root.xbox
        function onLaunchReady(launch) { root.launchRequested(launch) }
    }

    Component.onCompleted: {
        root.xbox.initialize()
        // A shelf search belongs to the header field: arriving with an empty
        // field must not show results from a previous visit.
        if (root.searchText === "" && root.xbox.searchQuery !== "")
            root.xbox.search("")
    }

    // The shell header owns the search field; debounce keystrokes here so a
    // fast typist cannot queue one store search per character.
    property Timer searchTimer: Timer {
        interval: 320
        onTriggered: root.xbox.search(root.searchText)
    }
    onSearchTextChanged: searchTimer.restart()

    readonly property var shownTitles: root.xbox.searchQuery !== "" ? root.xbox.searchResults : root.xbox.titles
    readonly property var hero: root.xbox.titles.length > 0 ? root.xbox.titles[0] : null
    readonly property var galleryChips: root.xbox.galleries.length > 0 ? root.xbox.galleries : [
        {key: "most-popular", label: qsTr("Most popular")},
        {key: "all-games", label: qsTr("All cloud games")},
        {key: "recently-added", label: qsTr("Recently added")},
        {key: "leaving-soon", label: qsTr("Leaving soon")},
        {key: "touch", label: qsTr("Touch controls")},
        {key: "native-mkb", label: qsTr("Keyboard and mouse")}
    ]

    function openGame(title) {
        if (!title)
            return
        root.xbox.openTitle(title.productId)
    }

    function closeOverlays() {
        if (settingsSheet.opened) {
            settingsSheet.close()
            return
        }
        if (signInPanel.opened) {
            signInPanel.close()
            return
        }
        if (root.xbox.selectedTitle) {
            root.xbox.closeTitle()
            return
        }
        if (root.xbox.searchQuery !== "")
            root.xbox.search("")
    }

    Keys.onPressed: event => {
        if (event.key === Qt.Key_Escape) {
            root.closeOverlays()
            event.accepted = true
        }
    }

    component ShelfChip: Button {
        id: chip
        required property string chipKey
        required property string label
        readonly property bool selected: root.xbox.gallery === chipKey && root.xbox.searchQuery === ""
        height: DesktopTokens.px(32)
        padding: 0
        leftPadding: DesktopTokens.px(14)
        rightPadding: DesktopTokens.px(14)
        focusPolicy: Qt.StrongFocus
        text: label
        font.family: DesktopTokens.bodyFont
        font.pixelSize: DesktopTokens.captionSize
        font.weight: Font.DemiBold
        background: Rectangle {
            radius: DesktopTokens.px(16)
            color: chip.selected ? "#FFFFFFFF" : chip.hovered || chip.activeFocus ? "#1FFFFFFF" : "#0DFFFFFF"
            border.width: chip.selected ? 0 : 1
            border.color: chip.activeFocus ? DesktopTokens.focus : "#1AFFFFFF"
        }
        contentItem: Text {
            text: chip.text
            color: chip.selected ? "#0B0F16" : DesktopTokens.textBody
            font: chip.font
            horizontalAlignment: Text.AlignHCenter
            verticalAlignment: Text.AlignVCenter
        }
        onClicked: {
            root.xbox.search("")
            root.xbox.loadGallery(chip.chipKey, true)
        }
    }

    component GameTile: ItemDelegate {
        id: tile
        required property var titleData
        width: DesktopTokens.px(150)
        height: DesktopTokens.px(150) * 3 / 2 + DesktopTokens.px(46)
        padding: 0
        hoverEnabled: true
        focusPolicy: Qt.StrongFocus
        Accessible.name: tile.titleData.title
        background: Item {}
        contentItem: Item {
            RoundedArtwork {
                id: art
                width: tile.width
                height: Math.round(tile.width * 3 / 2)
                artwork: String(tile.titleData.art && tile.titleData.art.poster || "")
                fallbackTitle: String(tile.titleData.title || "")
                fallbackColor: Theme.cartXbox
                cornerRadius: DesktopTokens.px(10)
                scrimStart: tile.hovered || tile.activeFocus ? 0.35 : 1
            }
            Rectangle {
                anchors.fill: art
                anchors.margins: -DesktopTokens.px(2)
                radius: DesktopTokens.px(12)
                color: "transparent"
                border.width: tile.activeFocus || tile.hovered ? 2 : 1
                border.color: tile.activeFocus ? DesktopTokens.focus : DesktopTokens.cardOutlineIdle
            }
            Row {
                anchors.left: art.left
                anchors.bottom: art.bottom
                anchors.margins: DesktopTokens.px(8)
                spacing: DesktopTokens.px(4)
                Repeater {
                    model: {
                        const inputs = tile.titleData.input || []
                        const badges = []
                        if (inputs.indexOf("touch") >= 0) badges.push("touch")
                        if (inputs.indexOf("mkb") >= 0) badges.push("mkb")
                        return badges
                    }
                    Rectangle {
                        id: badge
                        required property string modelData
                        width: badgeText.implicitWidth + DesktopTokens.px(10)
                        height: DesktopTokens.px(18)
                        radius: DesktopTokens.px(9)
                        color: "#B3000000"
                        Text {
                            id: badgeText
                            anchors.centerIn: parent
                            text: badge.modelData === "touch" ? qsTr("Touch") : qsTr("M+KB")
                            color: DesktopTokens.text
                            font.family: DesktopTokens.monoFont
                            font.pixelSize: DesktopTokens.tinySize
                            font.weight: Font.Bold
                        }
                    }
                }
            }
            Text {
                id: tileTitle
                anchors.top: art.bottom
                anchors.topMargin: DesktopTokens.px(7)
                width: tile.width
                text: String(tile.titleData.title || "")
                color: DesktopTokens.text
                elide: Text.ElideRight
                font.family: DesktopTokens.bodyFont
                font.pixelSize: DesktopTokens.captionSize
                font.weight: Font.DemiBold
            }
            Text {
                anchors.top: tileTitle.bottom
                anchors.topMargin: DesktopTokens.px(1)
                width: tile.width
                text: String(tile.titleData.publisher || "")
                color: DesktopTokens.textFaint
                elide: Text.ElideRight
                font.family: DesktopTokens.bodyFont
                font.pixelSize: DesktopTokens.smallSize
            }
        }
        onClicked: root.openGame(tile.titleData)
        onActiveFocusChanged: if (activeFocus) root.ensureVisible(tile)
    }

    function ensureVisible(item) {
        if (!item || !contentFlick)
            return
        const position = item.mapToItem(contentColumn, 0, 0)
        const top = position.y - DesktopTokens.px(80)
        const bottom = position.y + item.height - contentFlick.height + DesktopTokens.px(80)
        if (position.y < contentFlick.contentY + DesktopTokens.px(80))
            contentFlick.contentY = Math.max(0, top)
        else if (position.y + item.height > contentFlick.contentY + contentFlick.height)
            contentFlick.contentY = Math.min(contentFlick.contentHeight - contentFlick.height, bottom)
    }

    Flickable {
        id: contentFlick
        anchors.fill: parent
        contentWidth: width
        contentHeight: contentColumn.height
        clip: true
        boundsBehavior: Flickable.StopAtBounds
        ScrollBar.vertical: ScrollBar { policy: ScrollBar.AsNeeded }

        Column {
            id: contentColumn
            width: contentFlick.width
            spacing: DesktopTokens.px(18)

            // Hero: the first shelf title, matching the OpenNOW home balance.
            Item {
                width: parent.width
                height: DesktopTokens.px(300)
                visible: root.xbox.searchQuery === ""

                RoundedArtwork {
                    anchors.fill: parent
                    artwork: String(root.hero && root.hero.art && (root.hero.art.hero || root.hero.art.poster) || "")
                    fallbackTitle: String(root.hero && root.hero.title || "Xbox Cloud Gaming")
                    fallbackColor: Theme.cartXbox
                    cornerRadius: 0
                    scrimStart: 0.55
                }
                Rectangle {
                    anchors.fill: parent
                    gradient: Gradient {
                        orientation: Gradient.Horizontal
                        GradientStop { position: 0; color: "#E6000000" }
                        GradientStop { position: 0.62; color: "#66000000" }
                        GradientStop { position: 1; color: "#00000000" }
                    }
                }
                Column {
                    anchors.left: parent.left
                    anchors.leftMargin: DesktopTokens.px(28)
                    anchors.verticalCenter: parent.verticalCenter
                    width: Math.min(parent.width - DesktopTokens.px(80), DesktopTokens.px(560))
                    spacing: DesktopTokens.px(8)
                    Text {
                        text: qsTr("XBOX CLOUD GAMING")
                        color: Theme.cartXbox
                        font.family: DesktopTokens.monoFont
                        font.pixelSize: DesktopTokens.microSize
                        font.letterSpacing: 1.6
                        font.weight: Font.Bold
                    }
                    Text {
                        width: parent.width
                        text: String(root.hero && root.hero.title || qsTr("Cloud gaming catalog"))
                        color: DesktopTokens.text
                        elide: Text.ElideRight
                        font.family: DesktopTokens.displayFont
                        font.pixelSize: DesktopTokens.px(34)
                        font.weight: Font.Black
                        font.letterSpacing: -0.6
                        wrapMode: Text.NoWrap
                    }
                    Text {
                        width: parent.width
                        text: String(root.hero && (root.hero.shortDescription || root.hero.publisher) || "")
                        color: DesktopTokens.textBody
                        elide: Text.ElideRight
                        maximumLineCount: 2
                        wrapMode: Text.Wrap
                        font.family: DesktopTokens.bodyFont
                        font.pixelSize: DesktopTokens.bodySize
                    }
                    Row {
                        spacing: DesktopTokens.px(10)
                        DesktopButton {
                            primary: true
                            glyph: "desktop-play.svg"
                            glyphSize: DesktopTokens.px(11)
                            text: qsTr("Play")
                            enabled: root.hero !== null
                            onClicked: root.xbox.launchTitle(root.hero.productId)
                        }
                        DesktopButton {
                            text: qsTr("Details")
                            enabled: root.hero !== null
                            onClicked: root.openGame(root.hero)
                        }
                        DesktopButton {
                            glyph: "desktop-nav-settings.svg"
                            glyphSize: DesktopTokens.px(13)
                            text: qsTr("Player settings")
                            onClicked: settingsSheet.open()
                        }
                    }
                }
            }

            // Search and shelf chips.
            Item {
                width: parent.width
                height: DesktopTokens.px(34)
                Row {
                    x: DesktopTokens.px(28)
                    spacing: DesktopTokens.px(8)
                    Repeater {
                        model: root.galleryChips
                        ShelfChip {
                            required property var modelData
                            chipKey: String(modelData.key || "")
                            label: String(modelData.label || "")
                        }
                    }
                }
            }

            Item {
                width: parent.width
                height: DesktopTokens.px(22)
                Text {
                    x: DesktopTokens.px(28)
                    text: root.xbox.searchQuery !== ""
                        ? qsTr("Results for \"%1\"").arg(root.xbox.searchQuery)
                        : qsTr("%1 cloud games").arg(root.xbox.total || root.shownTitles.length)
                    color: DesktopTokens.textMuted
                    font.family: DesktopTokens.monoFont
                    font.pixelSize: DesktopTokens.captionSize
                    font.weight: Font.DemiBold
                }
            }

            Flow {
                id: grid
                x: DesktopTokens.px(28)
                width: Math.max(DesktopTokens.px(300), contentFlick.width - DesktopTokens.px(56))
                spacing: DesktopTokens.px(14)
                Repeater {
                    model: root.shownTitles
                    GameTile {
                        required property var modelData
                        titleData: modelData
                    }
                }
            }

            // Empty, loading, and failure states stay in the page so the
            // shell header never has to explain an Xbox problem.
            Column {
                x: DesktopTokens.px(28)
                width: contentFlick.width - DesktopTokens.px(56)
                spacing: DesktopTokens.px(10)
                visible: root.shownTitles.length === 0
                Text {
                    text: root.xbox.catalogError !== "" ? qsTr("The Xbox catalog is unavailable")
                        : root.xbox.searching || root.xbox.loading ? qsTr("Loading Xbox Cloud Gaming…")
                        : root.xbox.searchQuery !== "" ? qsTr("No cloud game matches that search")
                        : qsTr("No cloud games in this shelf")
                    color: DesktopTokens.text
                    font.family: DesktopTokens.displayFont
                    font.pixelSize: DesktopTokens.headingSize
                    font.weight: Font.Black
                }
                Text {
                    width: parent.width
                    text: root.xbox.catalogError !== "" ? root.xbox.catalogError : root.xbox.searchError
                    color: DesktopTokens.textBody
                    wrapMode: Text.Wrap
                    font.family: DesktopTokens.bodyFont
                    font.pixelSize: DesktopTokens.bodySize
                    visible: text !== ""
                }
                DesktopButton {
                    visible: root.xbox.catalogError !== ""
                    text: qsTr("Try again")
                    onClicked: root.xbox.loadGallery(root.xbox.gallery, true)
                }
            }

            Item {
                width: parent.width
                height: DesktopTokens.px(56)
                visible: root.xbox.searchQuery === "" && root.xbox.hasMore
                DesktopButton {
                    anchors.centerIn: parent
                    text: root.xbox.loadingMore ? qsTr("Loading…") : qsTr("Load more")
                    enabled: !root.xbox.loadingMore
                    onClicked: root.xbox.loadMore()
                }
            }

            Item { width: parent.width; height: DesktopTokens.px(24) }
        }
    }

    // Signed-out banner: the catalog works without an account, the player does
    // not, so the offer is explicit instead of a hidden requirement.
    Rectangle {
        anchors.right: parent.right
        anchors.rightMargin: DesktopTokens.px(24)
        anchors.bottom: parent.bottom
        anchors.bottomMargin: DesktopTokens.px(18)
        width: bannerRow.implicitWidth + DesktopTokens.px(28)
        height: DesktopTokens.px(48)
        radius: DesktopTokens.px(12)
        color: "#CC101722"
        border.width: 1
        border.color: "#26FFFFFF"
        visible: !root.xbox.signedIn
        z: 4
        Row {
            id: bannerRow
            anchors.centerIn: parent
            spacing: DesktopTokens.px(12)
            Text {
                anchors.verticalCenter: parent.verticalCenter
                text: root.xbox.signedIn
                    ? qsTr("Signed in as %1").arg(String(root.xbox.account.gamertag || ""))
                    : qsTr("Sign in to Xbox to play")
                color: DesktopTokens.textBody
                font.family: DesktopTokens.bodyFont
                font.pixelSize: DesktopTokens.captionSize
                font.weight: Font.DemiBold
            }
            DesktopButton {
                text: root.xbox.signedIn ? qsTr("Account") : qsTr("Sign in")
                primary: !root.xbox.signedIn
                onClicked: signInPanel.open()
            }
        }
    }

    DesktopXboxSignIn {
        id: signInPanel
        anchors.fill: parent
        xbox: root.xbox
        z: 20
    }

    DesktopXboxSettingsSheet {
        id: settingsSheet
        anchors.fill: parent
        xbox: root.xbox
        z: 20
    }

    DesktopXboxDetail {
        id: detail
        anchors.fill: parent
        xbox: root.xbox
        z: 18
        onPlayRequested: productId => root.xbox.launchTitle(productId)
        onSettingsRequested: settingsSheet.open()
    }
}
