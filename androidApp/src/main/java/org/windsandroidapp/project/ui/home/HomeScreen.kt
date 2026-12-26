package org.windsandroidapp.project.ui.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import org.windsandroidapp.project.ui.navigation.Routes

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(navController: NavHostController) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Shield") },
                colors = androidx.compose.material3.TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                )
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Text(
                text = "安全工具",
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                HomeCard(
                    modifier = Modifier.weight(1f),
                    icon = "\uD83D\uDD11",
                    title = "密码保险箱",
                    description = "管理密码",
                    onClick = { navController.navigate(Routes.PASSWORD_LIST) }
                )
                HomeCard(
                    modifier = Modifier.weight(1f),
                    icon = "\uD83D\uDCE1",
                    title = "网络监控",
                    description = "监控网络请求",
                    onClick = { navController.navigate(Routes.MONITOR) }
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                HomeCard(
                    modifier = Modifier.weight(1f),
                    icon = "\uD83D\uDCDD",
                    title = "加密笔记",
                    description = "安全记事",
                    onClick = { navController.navigate(Routes.NOTE_LIST) }
                )
                HomeCard(
                    modifier = Modifier.weight(1f),
                    icon = "\uD83D\uDCF8",
                    title = "离线证件照",
                    description = "一寸二寸·本地换底",
                    onClick = { navController.navigate(Routes.ID_PHOTO) }
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                HomeCard(
                    modifier = Modifier.weight(1f),
                    icon = "\uD83D\uDCC4",
                    title = "文件格式转换",
                    description = "Word ↔ PDF 离线转",
                    onClick = { navController.navigate(Routes.FILE_CONVERT) }
                )
                HomeCard(
                    modifier = Modifier.weight(1f),
                    icon = "\uD83E\uDDF9",
                    title = "隐私照片清理",
                    description = "抹除位置与 EXIF",
                    onClick = { navController.navigate(Routes.PHOTO_CLEAN) }
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                HomeCard(
                    modifier = Modifier.weight(1f),
                    icon = "\uD83D\uDDC4\uFE0F",
                    title = "加密文件箱",
                    description = "私密文件·隐藏加密",
                    onClick = { navController.navigate(Routes.VAULT) }
                )
                HomeCard(
                    modifier = Modifier.weight(1f),
                    icon = "\u2699\uFE0F",
                    title = "设置",
                    description = "备份与配置",
                    onClick = { navController.navigate(Routes.SETTINGS) }
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HomeCard(
    modifier: Modifier = Modifier,
    icon: String,
    title: String,
    description: String,
    onClick: () -> Unit
) {
    Card(
        onClick = onClick,
        modifier = modifier.height(140.dp),
        elevation = CardDefaults.cardElevation(2.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(16.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = icon,
                style = MaterialTheme.typography.headlineLarge
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Medium,
                textAlign = TextAlign.Center
            )
            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
        }
    }
}

