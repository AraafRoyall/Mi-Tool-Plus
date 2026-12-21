package com.maheshtechnicals.mitoolplus.royall.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.DeveloperBoard
import androidx.compose.material.icons.rounded.FlashOn
import androidx.compose.material.icons.rounded.SettingsEthernet
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.BorderStroke
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.runtime.Composable
import com.maheshtechnicals.mitoolplus.ui.components.SectionHeader
import com.maheshtechnicals.mitoolplus.ui.components.ToolFeatureCard
import com.maheshtechnicals.mitoolplus.ui.theme.MiCyan
import com.maheshtechnicals.mitoolplus.ui.theme.MiOrange
import com.maheshtechnicals.mitoolplus.ui.theme.StatusSuccess
import com.maheshtechnicals.mitoolplus.ui.theme.StatusWarning

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RoyallToolsHomeScreen(
    onBack: () -> Unit,
    onOpenAdb: () -> Unit,
    onOpenFastboot: () -> Unit,
    onOpenEdl: () -> Unit,
    onOpenHeimdall: () -> Unit
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                        Text("Royall Tools", style = MaterialTheme.typography.titleLarge)
                        Text(
                            "Device connection and flashing utilities",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Rounded.ArrowBack, contentDescription = "Back")
                    }
                }
            )
        }
    ) { insets ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(insets)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Text("ROYALL DEVICE SUITE", style = MaterialTheme.typography.labelMedium, color = MiCyan)
                    Text("Choose a tool", style = MaterialTheme.typography.headlineSmall)
                    Text(
                        "Each tool opens in its own workspace. More device services can be added here without mixing their controls.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            SectionHeader("Core tools", "Connection, diagnostics and bootloader operations")

            Row(
                modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Max),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                ToolFeatureCard(
                    title = "ADB",
                    subtitle = "USB, Wireless debugging, TCP/IP, shell and diagnostics",
                    badge = "Ready",
                    icon = Icons.Rounded.SettingsEthernet,
                    accentColor = MiCyan,
                    onClick = onOpenAdb,
                    modifier = Modifier.weight(1f).fillMaxHeight()
                )
                ToolFeatureCard(
                    title = "Fastboot",
                    subtitle = "Shared USB bootloader connection and device commands",
                    badge = "Ready",
                    icon = Icons.Rounded.FlashOn,
                    accentColor = MiOrange,
                    onClick = onOpenFastboot,
                    modifier = Modifier.weight(1f).fillMaxHeight()
                )
            }

            SectionHeader("Expansion tools", "Separate workspaces reserved for future integrations")

            Row(
                modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Max),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                ToolFeatureCard(
                    title = "EDL",
                    subtitle = "Qualcomm Emergency Download Mode tools",
                    badge = "Planned",
                    icon = Icons.Rounded.DeveloperBoard,
                    accentColor = StatusWarning,
                    onClick = onOpenEdl,
                    modifier = Modifier.weight(1f).fillMaxHeight()
                )
                ToolFeatureCard(
                    title = "Heimdall Flash",
                    subtitle = "Samsung device flashing workspace",
                    badge = "Planned",
                    icon = Icons.Rounded.Storage,
                    accentColor = Color(0xFFA78BFA),
                    onClick = onOpenHeimdall,
                    modifier = Modifier.weight(1f).fillMaxHeight()
                )
            }

            Spacer(Modifier.height(6.dp))
        }
    }
}
