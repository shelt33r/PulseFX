package dev.shelt33r.pulsefx.ui.icons

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

object AppIcons {
    private fun icon(name: String, block: ImageVector.Builder.() -> Unit): ImageVector =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply(block).build()

    val BluetoothAudio: ImageVector by lazy {
        icon("BluetoothAudio") {
            path(fill = SolidColor(Color.Black)) {
                moveTo(14.24f, 12.01f); lineTo(16.56f, 9.69f); curveTo(17.1f, 9.15f, 17.1f, 8.28f, 16.56f, 7.74f)
                lineTo(12.29f, 3.47f); curveTo(11.66f, 2.84f, 10.58f, 3.29f, 10.58f, 4.18f); verticalLineTo(9.84f)
                lineTo(7.41f, 6.67f); curveTo(7.02f, 6.28f, 6.39f, 6.28f, 6f, 6.67f); curveTo(5.61f, 7.06f, 5.61f, 7.69f, 6f, 8.08f)
                lineTo(9.91f, 12f); lineTo(6f, 15.92f); curveTo(5.61f, 16.31f, 5.61f, 16.94f, 6f, 17.33f)
                curveTo(6.39f, 17.72f, 7.02f, 17.72f, 7.41f, 17.33f); lineTo(10.58f, 14.16f); verticalLineTo(19.82f)
                curveTo(10.58f, 20.71f, 11.66f, 21.16f, 12.29f, 20.53f); lineTo(16.56f, 16.26f)
                curveTo(17.1f, 15.72f, 17.1f, 14.85f, 16.56f, 14.31f); lineTo(14.24f, 12.01f); close()
                moveTo(12.58f, 6.83f); lineTo(14.46f, 8.71f); lineTo(12.58f, 10.59f); verticalLineTo(6.83f); close()
                moveTo(14.46f, 15.29f); lineTo(12.58f, 17.17f); verticalLineTo(13.41f); lineTo(14.46f, 15.29f); close()
            }
        }
    }

    val ContentPaste: ImageVector by lazy {
        icon("ContentPaste") {
            path(fill = SolidColor(Color.Black)) {
                moveTo(19f, 2f); horizontalLineTo(14.82f); curveTo(14.4f, 0.84f, 13.3f, 0f, 12f, 0f)
                curveTo(10.7f, 0f, 9.6f, 0.84f, 9.18f, 2f); horizontalLineTo(5f)
                curveTo(3.9f, 2f, 3f, 2.9f, 3f, 4f); verticalLineTo(20f); curveTo(3f, 21.1f, 3.9f, 22f, 5f, 22f)
                horizontalLineTo(19f); curveTo(20.1f, 22f, 21f, 21.1f, 21f, 20f); verticalLineTo(4f)
                curveTo(21f, 2.9f, 20.1f, 2f, 19f, 2f); close()
                moveTo(12f, 2f); curveTo(12.55f, 2f, 13f, 2.45f, 13f, 3f); curveTo(13f, 3.55f, 12.55f, 4f, 12f, 4f)
                curveTo(11.45f, 4f, 11f, 3.55f, 11f, 3f); curveTo(11f, 2.45f, 11.45f, 2f, 12f, 2f); close()
                moveTo(19f, 20f); horizontalLineTo(5f); verticalLineTo(4f); horizontalLineTo(7f); verticalLineTo(7f)
                horizontalLineTo(17f); verticalLineTo(4f); horizontalLineTo(19f); verticalLineTo(20f); close()
            }
        }
    }

    val DeleteOutline: ImageVector by lazy {
        icon("DeleteOutline") {
            path(fill = SolidColor(Color.Black)) {
                moveTo(6f, 19f); curveTo(6f, 20.1f, 6.9f, 21f, 8f, 21f); horizontalLineTo(16f)
                curveTo(17.1f, 21f, 18f, 20.1f, 18f, 19f); verticalLineTo(7f); horizontalLineTo(6f); verticalLineTo(19f); close()
                moveTo(8f, 9f); horizontalLineTo(16f); verticalLineTo(19f); horizontalLineTo(8f); verticalLineTo(9f); close()
                moveTo(15.5f, 4f); lineTo(14.5f, 3f); horizontalLineTo(9.5f); lineTo(8.5f, 4f); horizontalLineTo(5f)
                verticalLineTo(6f); horizontalLineTo(19f); verticalLineTo(4f); horizontalLineTo(15.5f); close()
            }
        }
    }

    val Download: ImageVector by lazy {
        icon("Download") {
            path(fill = SolidColor(Color.Black)) {
                moveTo(19f, 9f); horizontalLineTo(15f); verticalLineTo(3f); horizontalLineTo(9f); verticalLineTo(9f)
                horizontalLineTo(5f); lineTo(12f, 16f); lineTo(19f, 9f); close()
                moveTo(5f, 18f); verticalLineTo(20f); horizontalLineTo(19f); verticalLineTo(18f); horizontalLineTo(5f); close()
            }
        }
    }

    val FileOpen: ImageVector by lazy {
        icon("FileOpen") {
            path(fill = SolidColor(Color.Black)) {
                moveTo(15f, 22f); horizontalLineTo(6f); curveTo(4.9f, 22f, 4f, 21.1f, 4f, 20f); verticalLineTo(4f)
                curveTo(4f, 2.9f, 4.9f, 2f, 6f, 2f); horizontalLineTo(14f); lineTo(20f, 8f); verticalLineTo(14f)
                horizontalLineTo(18f); verticalLineTo(9f); horizontalLineTo(13f); verticalLineTo(4f); horizontalLineTo(6f)
                verticalLineTo(20f); horizontalLineTo(15f); verticalLineTo(22f); close()
                moveTo(19f, 21.66f); lineTo(16.76f, 19.42f); lineTo(19f, 17.17f); lineTo(20.41f, 18.59f)
                lineTo(19.59f, 19.41f); lineTo(22f, 21.82f); lineTo(20.59f, 23.24f); lineTo(19f, 21.66f); close()
            }
        }
    }

    val Headphones: ImageVector by lazy {
        icon("Headphones") {
            path(fill = SolidColor(Color.Black)) {
                moveTo(12f, 3f); curveTo(7.03f, 3f, 3f, 7.03f, 3f, 12f); verticalLineTo(19f)
                curveTo(3f, 20.1f, 3.9f, 21f, 5f, 21f); horizontalLineTo(9f); verticalLineTo(13f); horizontalLineTo(5f)
                verticalLineTo(12f); curveTo(5f, 8.13f, 8.13f, 5f, 12f, 5f); curveTo(15.87f, 5f, 19f, 8.13f, 19f, 12f)
                verticalLineTo(13f); horizontalLineTo(15f); verticalLineTo(21f); horizontalLineTo(19f)
                curveTo(20.1f, 21f, 21f, 20.1f, 21f, 19f); verticalLineTo(12f); curveTo(21f, 7.03f, 16.97f, 3f, 12f, 3f); close()
            }
        }
    }

    val Link: ImageVector by lazy {
        icon("Link") {
            path(fill = SolidColor(Color.Black)) {
                moveTo(3.9f, 12f); curveTo(3.9f, 10.29f, 5.29f, 8.9f, 7f, 8.9f); horizontalLineTo(11f); verticalLineTo(7f)
                horizontalLineTo(7f); curveTo(4.24f, 7f, 2f, 9.24f, 2f, 12f); curveTo(2f, 14.76f, 4.24f, 17f, 7f, 17f)
                horizontalLineTo(11f); verticalLineTo(15.1f); horizontalLineTo(7f); curveTo(5.29f, 15.1f, 3.9f, 13.71f, 3.9f, 12f); close()
                moveTo(8f, 13f); horizontalLineTo(16f); verticalLineTo(11f); horizontalLineTo(8f); verticalLineTo(13f); close()
                moveTo(17f, 7f); horizontalLineTo(13f); verticalLineTo(8.9f); horizontalLineTo(17f)
                curveTo(18.71f, 8.9f, 20.1f, 10.29f, 20.1f, 12f); curveTo(20.1f, 13.71f, 18.71f, 15.1f, 17f, 15.1f)
                horizontalLineTo(13f); verticalLineTo(17f); horizontalLineTo(17f); curveTo(19.76f, 17f, 22f, 14.76f, 22f, 12f)
                curveTo(22f, 9.24f, 19.76f, 7f, 17f, 7f); close()
            }
        }
    }

    val LinkOff: ImageVector by lazy {
        icon("LinkOff") {
            path(fill = SolidColor(Color.Black)) {
                moveTo(17f, 7f); horizontalLineTo(13f); verticalLineTo(8.9f); horizontalLineTo(17f)
                curveTo(18.71f, 8.9f, 20.1f, 10.29f, 20.1f, 12f); curveTo(20.1f, 12.97f, 19.65f, 13.84f, 18.95f, 14.41f)
                lineTo(20.38f, 15.84f); curveTo(21.38f, 14.88f, 22f, 13.52f, 22f, 12f)
                curveTo(22f, 9.24f, 19.76f, 7f, 17f, 7f); close()
                moveTo(2f, 4.27f); lineTo(5.11f, 7.38f); curveTo(3.26f, 8.15f, 2f, 9.93f, 2f, 12f)
                curveTo(2f, 14.76f, 4.24f, 17f, 7f, 17f); horizontalLineTo(11f); verticalLineTo(15.1f); horizontalLineTo(7f)
                curveTo(5.29f, 15.1f, 3.9f, 13.71f, 3.9f, 12f); curveTo(3.9f, 10.51f, 4.97f, 9.26f, 6.4f, 8.97f)
                lineTo(9.43f, 12f); horizontalLineTo(8f); verticalLineTo(13f); horizontalLineTo(10.43f); lineTo(19.73f, 22.3f)
                lineTo(21f, 21.03f); lineTo(3.27f, 3f); lineTo(2f, 4.27f); close()
            }
        }
    }

    val MusicNote: ImageVector by lazy {
        icon("MusicNote") {
            path(fill = SolidColor(Color.Black)) {
                moveTo(12f, 3f); verticalLineTo(13.55f); curveTo(11.41f, 13.21f, 10.73f, 13f, 10f, 13f)
                curveTo(7.79f, 13f, 6f, 14.79f, 6f, 17f); curveTo(6f, 19.21f, 7.79f, 21f, 10f, 21f)
                curveTo(12.21f, 21f, 14f, 19.21f, 14f, 17f); verticalLineTo(7f); horizontalLineTo(18f); verticalLineTo(3f)
                horizontalLineTo(12f); close()
            }
        }
    }

    val NotificationsActive: ImageVector by lazy {
        icon("NotificationsActive") {
            path(fill = SolidColor(Color.Black)) {
                moveTo(12f, 22f); curveTo(13.1f, 22f, 14f, 21.1f, 14f, 20f); horizontalLineTo(10f)
                curveTo(10f, 21.1f, 10.9f, 22f, 12f, 22f); close()
                moveTo(18f, 16f); verticalLineTo(11f); curveTo(18f, 7.93f, 16.36f, 5.36f, 13.5f, 4.68f); verticalLineTo(4f)
                curveTo(13.5f, 3.17f, 12.83f, 2.5f, 12f, 2.5f); curveTo(11.17f, 2.5f, 10.5f, 3.17f, 10.5f, 4f); verticalLineTo(4.68f)
                curveTo(7.63f, 5.36f, 6f, 7.92f, 6f, 11f); verticalLineTo(16f); lineTo(4f, 18f); verticalLineTo(19f)
                horizontalLineTo(20f); verticalLineTo(18f); lineTo(18f, 16f); close()
                moveTo(7.58f, 4.08f); lineTo(6.15f, 2.65f); curveTo(3.75f, 4.48f, 2.17f, 7.3f, 2.03f, 10.5f); horizontalLineTo(4.03f)
                curveTo(4.18f, 7.85f, 5.54f, 5.53f, 7.58f, 4.08f); close()
                moveTo(19.97f, 10.5f); horizontalLineTo(21.97f); curveTo(21.82f, 7.3f, 20.24f, 4.48f, 17.85f, 2.65f)
                lineTo(16.43f, 4.08f); curveTo(18.45f, 5.53f, 19.82f, 7.85f, 19.97f, 10.5f); close()
            }
        }
    }

    val Speaker: ImageVector by lazy {
        icon("Speaker") {
            path(fill = SolidColor(Color.Black)) {
                moveTo(17f, 2f); horizontalLineTo(7f); curveTo(5.9f, 2f, 5f, 2.9f, 5f, 4f); verticalLineTo(20f)
                curveTo(5f, 21.1f, 5.9f, 22f, 7f, 22f); horizontalLineTo(17f); curveTo(18.1f, 22f, 19f, 21.1f, 19f, 20f)
                verticalLineTo(4f); curveTo(19f, 2.9f, 18.1f, 2f, 17f, 2f); close()
                moveTo(12f, 4f); curveTo(13.1f, 4f, 14f, 4.9f, 14f, 6f); curveTo(14f, 7.1f, 13.1f, 8f, 12f, 8f)
                curveTo(10.9f, 8f, 10f, 7.1f, 10f, 6f); curveTo(10f, 4.9f, 10.9f, 4f, 12f, 4f); close()
                moveTo(12f, 20f); curveTo(9.24f, 20f, 7f, 17.76f, 7f, 15f); curveTo(7f, 12.24f, 9.24f, 10f, 12f, 10f)
                curveTo(14.76f, 10f, 17f, 12.24f, 17f, 15f); curveTo(17f, 17.76f, 14.76f, 20f, 12f, 20f); close()
            }
        }
    }

    val Tune: ImageVector by lazy {
        icon("Tune") {
            path(fill = SolidColor(Color.Black)) {
                moveTo(3f, 17f); verticalLineTo(19f); horizontalLineTo(9f); verticalLineTo(17f); horizontalLineTo(3f); close()
                moveTo(3f, 5f); verticalLineTo(7f); horizontalLineTo(13f); verticalLineTo(5f); horizontalLineTo(3f); close()
                moveTo(13f, 21f); verticalLineTo(19f); horizontalLineTo(21f); verticalLineTo(17f); horizontalLineTo(13f); verticalLineTo(15f); horizontalLineTo(11f); verticalLineTo(21f); horizontalLineTo(13f); close()
                moveTo(7f, 9f); verticalLineTo(11f); horizontalLineTo(3f); verticalLineTo(13f); horizontalLineTo(7f); verticalLineTo(15f); horizontalLineTo(9f); verticalLineTo(9f); horizontalLineTo(7f); close()
                moveTo(21f, 13f); verticalLineTo(11f); horizontalLineTo(11f); verticalLineTo(13f); horizontalLineTo(21f); close()
                moveTo(15f, 9f); horizontalLineTo(17f); verticalLineTo(7f); horizontalLineTo(21f); verticalLineTo(5f); horizontalLineTo(17f); verticalLineTo(3f); horizontalLineTo(15f); verticalLineTo(9f); close()
            }
        }
    }

    val Upload: ImageVector by lazy {
        icon("Upload") {
            path(fill = SolidColor(Color.Black)) {
                moveTo(9f, 16f); horizontalLineTo(15f); verticalLineTo(10f); horizontalLineTo(19f)
                lineTo(12f, 3f); lineTo(5f, 10f); horizontalLineTo(9f); verticalLineTo(16f); close()
                moveTo(5f, 18f); verticalLineTo(20f); horizontalLineTo(19f); verticalLineTo(18f); horizontalLineTo(5f); close()
            }
        }
    }

    val Usb: ImageVector by lazy {
        icon("Usb") {
            path(fill = SolidColor(Color.Black)) {
                moveTo(15f, 7f); verticalLineTo(11f); horizontalLineTo(16f); verticalLineTo(13f); horizontalLineTo(13f)
                verticalLineTo(5f); horizontalLineTo(15f); lineTo(12f, 1f); lineTo(9f, 5f); horizontalLineTo(11f)
                verticalLineTo(13f); horizontalLineTo(8f); verticalLineTo(10.93f); curveTo(8.7f, 10.56f, 9.2f, 9.85f, 9.2f, 9f)
                curveTo(9.2f, 7.79f, 8.21f, 6.8f, 7f, 6.8f); curveTo(5.79f, 6.8f, 4.8f, 7.79f, 4.8f, 9f)
                curveTo(4.8f, 9.85f, 5.3f, 10.56f, 6f, 10.93f); verticalLineTo(13f); curveTo(6f, 14.11f, 6.89f, 15f, 8f, 15f)
                horizontalLineTo(11f); verticalLineTo(18.05f); curveTo(10.29f, 18.42f, 9.8f, 19.15f, 9.8f, 20f)
                curveTo(9.8f, 21.21f, 10.79f, 22.2f, 12f, 22.2f); curveTo(13.21f, 22.2f, 14.2f, 21.21f, 14.2f, 20f)
                curveTo(14.2f, 19.15f, 13.71f, 18.42f, 13f, 18.05f); verticalLineTo(15f); horizontalLineTo(16f)
                curveTo(17.11f, 15f, 18f, 14.11f, 18f, 13f); verticalLineTo(11f); horizontalLineTo(19f); verticalLineTo(7f)
                horizontalLineTo(15f); close()
            }
        }
    }
}
