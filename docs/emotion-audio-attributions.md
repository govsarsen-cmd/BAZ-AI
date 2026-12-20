# Emotion audio attributions

BAZ includes short prerecorded human vocal reactions as local OGG resources. The Gradle task `downloadEmotionSounds` downloads these files from Wikimedia Commons into generated Android resources before `preBuild`. Playback is local after installation; no sound is fetched while the app is running.

| BAZ tag | Asset | Source / author | License |
|---|---|---|---|
| `[laugh]` | `Laughter.ogg` | [Ezwa / PDSounds](https://commons.wikimedia.org/wiki/File:Laughter.ogg) | Public domain, released by author |
| `[chuckle]` | `En-us-hehe.ogg` | [DroEsperanto](https://commons.wikimedia.org/wiki/File:En-us-hehe.ogg) | Public domain, released by author |
| `[sigh]` | `Three_sighs.ogg` | [ezwa / PDSounds](https://commons.wikimedia.org/wiki/File:Three_sighs.ogg) | Public domain, released by author |
| `[hmm]` | `Mmm_sound.ogg` | [Hellric10](https://commons.wikimedia.org/wiki/File:Mmm_sound.ogg) | CC BY-SA 4.0 |
| `[gasp]` | `Dragon_wheeze.ogg` | [gregoryweir / PDSounds](https://commons.wikimedia.org/wiki/File:Dragon_wheeze.ogg) | Public domain, released by author |
| `[snort]` | `Nl-snort.ogg` | [Marcel Coenders](https://commons.wikimedia.org/wiki/File:Nl-snort.ogg) | CC BY-SA 3.0 |

The CC BY-SA files are redistributed with attribution and links to their license pages above. The source recordings are used as short effects; playback is capped at 2.4 seconds so multi-take recordings do not run in full.
