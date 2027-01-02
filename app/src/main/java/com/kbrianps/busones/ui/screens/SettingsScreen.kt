package com.kbrianps.busones.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kbrianps.busones.BuildConfig
import com.kbrianps.busones.R
import com.kbrianps.busones.ui.theme.ActionBlue

@Composable
fun SettingsScreen(
    showRoutes: Boolean,
    showNumbers: Boolean,
    onShowRoutes: (Boolean) -> Unit,
    onShowNumbers: (Boolean) -> Unit,
    onBack: () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.surface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 6.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onBack) {
                    Icon(
                        painter = painterResource(R.drawable.ic_back),
                        contentDescription = "Voltar",
                        tint = MaterialTheme.colorScheme.onBackground,
                    )
                }
                Text(
                    text = "Ajustes",
                    fontSize = 20.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onBackground,
                )
            }
            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp),
            ) {
                OptionRow("Mostrar o trajeto", "Desenha no mapa o caminho das linhas fixadas.", showRoutes, onShowRoutes)
                OptionRow("Mostrar o número da linha", "Troca a gota, que aponta a direção, pelo número.", showNumbers, onShowNumbers)

                HorizontalDivider(Modifier.padding(vertical = 16.dp))
                SectionTitle("Ônibus sem sinal")
                Text(
                    text = "Depois de 2 minutos sem GPS, o ônibus fica vazado no mapa e aparece como sem sinal. Ele pode já ter passado do lugar mostrado ou estar atrasado. Depois de 10 minutos, sai do mapa.\n\nEntre uma leitura do GPS e outra, o mapa move o ônibus pelo trajeto na velocidade recente dele. É uma estimativa: a hora ao lado de cada ônibus é a da última leitura de verdade.\n\nÔnibus na garagem ou parado fora do trajeto não aparece no mapa.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                HorizontalDivider(Modifier.padding(vertical = 16.dp))
                Text(
                    text = "Busones ${BuildConfig.VERSION_NAME}",
                    fontWeight = FontWeight.SemiBold,
                    style = MaterialTheme.typography.bodyLarge,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "Ônibus do Rio de Janeiro em tempo real. Sem anúncios, sem cadastro, sem rastreamento e sem compras dentro do app.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                HorizontalDivider(Modifier.padding(vertical = 16.dp))
                SectionTitle("Dados e créditos")
                InfoLine("Posições dos ônibus", "ITS / SMTR — Prefeitura do Rio de Janeiro")
                InfoLine("Linhas, traçados e paradas", "GTFS oficial da SMTR (CC BY 4.0), preparado pelo projeto busones")
                InfoLine("Mapa", "© colaboradores do OpenStreetMap e OpenMapTiles, servido pelo OpenFreeMap e desenhado com MapLibre")
                InfoLine("Regra de previsão", "Paradas e distância, sem inventar minutos; a idade do dado aparece em cada ônibus.")

                HorizontalDivider(Modifier.padding(vertical = 16.dp))
                SectionTitle("Privacidade")
                Text(
                    text = "A localização é opcional e usada só no aparelho para centralizar o mapa e listar pontos próximos. Linhas e ônibus fixados ficam salvos localmente. O app não inclui SDKs de anúncios, Firebase, Google Play Services, faturamento ou analytics.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                Spacer(Modifier.height(24.dp))
                Text(
                    text = "Código aberto sob GPL-3.0-or-later. Feed público da Prefeitura, sem vínculo oficial.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

@Composable
private fun OptionRow(title: String, detail: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .toggleable(value = checked, role = Role.Switch, onValueChange = onChange)
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            Modifier
                .weight(1f)
                .padding(end = 16.dp),
        ) {
            Text(title, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            Text(detail, fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(
            checked = checked,
            onCheckedChange = null,
            colors = SwitchDefaults.colors(
                checkedTrackColor = ActionBlue,
                uncheckedThumbColor = Color.White,
                uncheckedTrackColor = Color(0xFF8A949B),
                uncheckedBorderColor = Color(0xFF8A949B),
            ),
        )
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text = text,
        fontSize = 17.sp,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(bottom = 6.dp, top = 2.dp),
    )
}

@Composable
private fun InfoLine(title: String, body: String) {
    Column(Modifier.padding(bottom = 8.dp)) {
        Text(text = title, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
        Text(text = body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
