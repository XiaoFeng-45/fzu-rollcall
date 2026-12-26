package cn.fzu.rollcall.ui.theme

import androidx.compose.ui.graphics.Color

// 暖瓷白与墨黑主色板（保留原有公开符号名以兼容现有引用）
val FzuGreen = Color(0xFF171719)
val FzuGreenBright = Color(0xFF2B2B2E)
val FzuGreenDark = Color(0xFF111113)
val FzuGreenSoft = Color(0xFFEFEDE7)
val FzuGreenBorder = Color(0xFFDAD6CE)
val FzuInk = Color(0xFF171719)
val FzuMuted = Color(0xFF686763)
val FzuLine = Color(0xFFE8E5DF)
val FzuPageBg = Color(0xFFF5F3EE)
val PorcelainBgTop = Color(0xFFF8F6F2)
val PorcelainBgMid = Color(0xFFF5F3EE)
val PorcelainBgBottom = Color(0xFFF1EFE9)
val InkHairlineLight = Color(0x13171719)
val FzuAmber = Color(0xFF9A5B00)
val FzuAmberDark = Color(0xFF6E4100)
val FzuAmberMuted = Color(0xFF9A6A1F)
val FzuAmberAction = Color(0xFFC47A00)
val FzuAmberBg = Color(0xFFFFF3D9)
val FzuAmberIconBg = Color(0xFFFFE3A6)

// 暖瓷白墨黑主色系（Material 3 Light）
val CampusBluePrimary = FzuGreen
val CampusBlueOnPrimary = Color(0xFFFFFFFF)
val CampusBluePrimaryContainer = FzuGreenSoft
val CampusBlueOnPrimaryContainer = FzuGreenDark

val CampusSecondary = Color(0xFF52514E)
val CampusOnSecondary = Color(0xFFFFFFFF)
val CampusSecondaryContainer = Color(0xFFEBE8E1)
val CampusOnSecondaryContainer = Color(0xFF1E1E20)

val CampusTertiary = Color(0xFF6B655D)
val CampusOnTertiary = Color(0xFFFFFFFF)
val CampusTertiaryContainer = Color(0xFFEDE8E0)
val CampusOnTertiaryContainer = Color(0xFF282420)

val LightBackground = FzuPageBg
val LightOnBackground = FzuInk
val LightSurface = FzuPageBg
val LightOnSurface = FzuInk
val LightSurfaceVariant = Color(0xFFECE9E2)
val LightOnSurfaceVariant = FzuMuted
val LightSurfaceContainerLowest = Color(0xFFFFFFFF)
val LightSurfaceContainerLow = Color(0xFFFFFFFF)
val LightSurfaceContainer = Color(0xFFF1EFE9)
val LightSurfaceContainerHigh = Color(0xFFEAE7E0)
val LightSurfaceContainerHighest = Color(0xFFE4E0D8)
val LightOutline = Color(0xFF9C9992)
val LightOutlineVariant = FzuLine

val LightError = Color(0xFFB3261E)
val LightOnError = Color(0xFFFFFFFF)
val LightErrorContainer = Color(0xFFF9DEDC)
val LightOnErrorContainer = Color(0xFF410E0B)

// 暖墨暗色主色系（Material 3 Dark）
val DarkCampusBluePrimary = Color(0xFFF2F0EB)
val DarkCampusBlueOnPrimary = Color(0xFF171719)
val DarkCampusBluePrimaryContainer = Color(0xFF2E2E32)
val DarkCampusBlueOnPrimaryContainer = Color(0xFFF2F0EB)

val DarkCampusSecondary = Color(0xFFC8C5BE)
val DarkCampusOnSecondary = Color(0xFF1C1C1F)
val DarkCampusSecondaryContainer = Color(0xFF333235)
val DarkCampusOnSecondaryContainer = Color(0xFFE8E5DF)

val DarkCampusTertiary = Color(0xFFB8B2A8)
val DarkCampusOnTertiary = Color(0xFF1F1D1B)
val DarkCampusTertiaryContainer = Color(0xFF35322E)
val DarkCampusOnTertiaryContainer = Color(0xFFE6E1D9)

val DarkBackground = Color(0xFF111113)
val DarkOnBackground = Color(0xFFF3F1EC)
val DarkSurface = Color(0xFF111113)
val DarkOnSurface = Color(0xFFF3F1EC)
val DarkSurfaceVariant = Color(0xFF2B2B2F)
val DarkOnSurfaceVariant = Color(0xFFB3B1AC)
val DarkSurfaceContainerLowest = Color(0xFF0C0C0E)
val DarkSurfaceContainerLow = Color(0xFF1B1B1E)
val DarkSurfaceContainer = Color(0xFF222226)
val DarkSurfaceContainerHigh = Color(0xFF2B2B30)
val DarkSurfaceContainerHighest = Color(0xFF34343A)
val DarkOutline = Color(0xFF7D7B76)
val DarkOutlineVariant = Color(0xFF323237)

val DarkError = Color(0xFFF2B8B5)
val DarkOnError = Color(0xFF601410)
val DarkErrorContainer = Color(0xFF8C1D18)
val DarkOnErrorContainer = Color(0xFFF9DEDC)

// 状态色：成功绿、失败红、等待琥珀、跳过灰（Light / Dark）
val SuccessGreenLight = Color(0xFF12704A)
val SuccessContainerLight = Color(0xFFE6F4EC)
val OnSuccessContainerLight = Color(0xFF0E5233)

val SuccessGreenDark = Color(0xFF7DDA95)
val SuccessContainerDark = Color(0xFF0E441E)
val OnSuccessContainerDark = Color(0xFFD7F5DF)

val FailedRedLight = Color(0xFFB3261E)
val FailedContainerLight = Color(0xFFFCE8E6)
val OnFailedContainerLight = Color(0xFF5F1410)

val FailedRedDark = Color(0xFFF28B82)
val FailedContainerDark = Color(0xFF5C1916)
val OnFailedContainerDark = Color(0xFFFCE8E6)

val WaitingAmberLight = FzuAmber
val WaitingContainerLight = FzuAmberBg
val OnWaitingContainerLight = FzuAmberDark

val WaitingAmberDark = Color(0xFFFFC971)
val WaitingContainerDark = Color(0xFF593800)
val OnWaitingContainerDark = Color(0xFFFFE5B8)

val SkippedGrayLight = Color(0xFF666561)
val SkippedContainerLight = Color(0xFFEFEDE7)
val OnSkippedContainerLight = Color(0xFF33322F)

val SkippedGrayDark = Color(0xFFB6B4AE)
val SkippedContainerDark = Color(0xFF2B2A29)
val OnSkippedContainerDark = Color(0xFFE4E2DC)
