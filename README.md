# Busones v2

App Android nativo do Busones para o município do Rio de Janeiro: ônibus em
tempo real, **sem anúncios**, sem cadastro e sem rastreadores. Esta é a
primeira camada (os alicerces): mapa, catálogo offline, feed ao vivo e regras
de honestidade dos dados.

## O que já funciona

- **Mapa** do Rio ocupando a tela (OpenFreeMap desenhado com MapLibre, estilo
  próprio e simples). Cada linha fixada tem uma cor só dela; o ônibus é uma gota
  que aponta para onde vai e o usuário é um pino vermelho.
- **Fixar**: até 9 linhas e 3 ônibus, todos juntos no mapa inicial, com os
  números em uma coluna lateral. Ida, Volta ou Ambos fica salvo por linha.
- **Busca offline** em 494 linhas (número ou nome, sem acento).
- **Linha ao vivo**: direções do GTFS, ônibus com idade do fix, velocidade,
  sentido confirmado pelo `shape_id`/`direction_id` do feed e próxima parada
  com distância — **sem inventar minutos**.
- **Paradas**: lista por sentido com BRS/plataforma; ao tocar numa parada,
  mostra os próximos ônibus daquele sentido por número de paradas e distância.
- **Perto de mim**: localização opcional no aparelho; lista pontos em até 700 m
  com as linhas que passam em cada um.
- **Sem sinal**: depois de 2 min sem GPS o ônibus fica vazado no mapa e aparece
  como "sem sinal", com a idade da última posição.
- **Ajustes**: trajeto das linhas fixadas, número no lugar da gota, privacidade,
  créditos e fontes. O app tem só tema claro.
- **Deep link** `busones://line/474` (também base para links futuros).

## O que NÃO tem (por escolha)

- Zero SDK de anúncio (AdMob, Meta Audience Network, InMobi, Pangle, Vungle,
  Mintegral etc.), zero Firebase, zero Google Play Services, zero Billing.
- Só 4 permissões úteis: `INTERNET`, `ACCESS_NETWORK_STATE`,
  `ACCESS_COARSE_LOCATION`, `ACCESS_FINE_LOCATION`.
- `allowBackup=false`, backup/transferência extraídos vazios, sem tráfego em
  texto claro (`usesCleartextTraffic=false`), `targetSdk 36`.

## Dados

| Fonte | Uso |
|---|---|
| `its.mobilidade.rio/v1/geolocalizacao/veiculos?servico=LINHA` | Posições ao vivo por linha; o feed já traz `sentido`, `shape_id`, `direction_id` e `datetime`. |
| GTFS oficial da SMTR, exportado pelo projeto [busones](https://github.com/kbrianps/busones) | `assets/gtfs/`: 494 linhas, traçados decodificados, paradas, distância ao longo do shape e índice parada→linhas. |
| OpenStreetMap (tiles Mapnik) | Mapa base. |

Regras de higiene no cliente (ver `core/data/ItsFeed.kt`):

- um fix por veículo (o mais novo, empate prefere quem tem `shape_id`);
- corte de idade de 10 min, com aviso de sem sinal a partir de 2 min — ônibus antigo não fica fantasma no mapa, mas o
  último fix é retido contra o stub/parcial do minuto aberto do ITS;
- idade calculada contra o relógio do servidor (`Date` da resposta), não só o
  relógio do aparelho;
- sentido vem do `sentido`/`direction_id` do feed; o `shape_id` só desempata
  variantes dentro desse sentido (fornecedores do ITS às vezes mandam shape de
  outro sentido), e a geometria é o último recurso; nunca de dois polls;
- posição ao longo do traçado e próxima parada derivadas do GTFS, com
  continuidade pelo último `alongM` do veículo em trechos sobrepostos.

Limitações conhecidas desta primeira versão: o mapa usa tiles públicos do
OpenStreetMap (para produção, apontar para tiles próprios como o `busones` já
faz); ETA em minutos ainda não existe; BRT vem pelo ITS (`modo=brt`), não pelo
GTFS-RT; e o catálogo GTFS é estático no APK (a sincronização periódica é a
próxima camada).

## Navegador (PWA)

O Busones também roda no navegador, em `web/`: mesma busca offline, fixados,
mapa (MapLibre + OpenFreeMap), linha ao vivo com as mesmas regras de higiene,
paradas, “Perto de mim”, ajustes e PWA instalável — sem anúncios nem
rastreadores.

O feed ITS **não envia cabeçalhos CORS**; por isso a PWA fala com `/api/its` no
mesmo domínio. Há dois caminhos:

- **Local (já funciona):** `python3 web/serve.py` → <http://127.0.0.1:8000/>
  (`?linha=474` abre direto uma linha). O `serve.py` serve `web/` e faz o proxy
  `/api/its?servico=...` para o ITS.
- **Produção:** `web/worker/` (Cloudflare Worker + assets estáticos) publica
  `web/` e atende `/api/its` com cache curto de 5 s. Falta apenas criar o
  Worker/domínio (não fiz deploy sem pedir).

Testes do núcleo web (mesmas regras do Kotlin): `node web/core.test.cjs`.

Limitações do navegador: geolocalização exige HTTPS ou localhost; tiles do
OpenStreetMap são públicos; ETA em minutos, acompanhamento de viagem e alertas
de chegada continuam sendo as próximas camadas.

## Arquitetura

```
app/src/main/java/com/kbrianps/busones/
  core/model/        Pt, LineSummary, LineDir, Bus, StopItem, ItsSnapshot
  core/geo/          polyline, projeção no traçado, próxima parada, busca
  core/data/         GtfsAssets (assets), ItsClient (OkHttp), ItsFeed (parse +
                     higiene), BusRepository, AppPreferences (DataStore)
  ui/                BusonesViewModel + UiState
  ui/components/     BusMap (MapLibre), LineBadge
  ui/screens/        HomeScreen, LineSheet, NearbySheet, SettingsScreen
  ui/theme/          Material 3 claro
```

- `app/src/main/assets/gtfs/` — catálogo offline (7 MB, derivado do GTFS CC BY 4.0).
- `app/src/test/` — testes unitários puros (polyline, projeção, sentido,
  higiene, parse do ITS, busca, distância).
- `web/` — PWA (HTML/CSS/JS sem build): `core.js` (regras puras), `app.js`,
  `serve.py` (dev + proxy ITS), `sw.js`/`manifest.webmanifest`, `worker/`
  (proxy de produção no Cloudflare), `assets/gtfs/` e MapLibre local.

## Build

Requer JDK 17+ (usei JDK 21), SDK Android com plataforma 36 e build-tools 36.
O Gradle wrapper baixa o Gradle 8.13; o AGP é 8.11.1.

```bash
export JAVA_HOME=~/.jdk/jdk-21
export ANDROID_HOME=~/Android/Sdk
export GRADLE_USER_HOME=/tmp/opencode/gradle-home   # nesta máquina ~/.gradle está quebrado
./gradlew testDebugUnitTest assembleDebug
./gradlew assembleRelease
```

Saídas:

- debug: `app/build/outputs/apk/debug/app-debug.apk` (`com.kbrianps.busones.debug`)
- release assinado, um por processador: `app/build/outputs/apk/release/app-arm64-v8a-release.apk`
  (celulares atuais), `app-armeabi-v7a-release.apk` e `app-x86_64-release.apk` (`com.kbrianps.busones`)

O release usa `keystore/busones-release.jks` + `keystore.properties`, ambos
**fora do git** (veja `.gitignore`). Faça backup do keystore e da senha: sem
eles não dá para atualizar o app no Play Store.

## Testar no emulador

```bash
adb install -r app/build/outputs/apk/release/app-x86_64-release.apk
adb shell am start -a android.intent.action.VIEW -d 'busones://line/474' com.kbrianps.busones
```

## Próximos passos

1. Serviço em primeiro plano de acompanhamento de viagem + alertas por
   geofence (inspirado no `TripMonitorForegroundService`/
   `GeofenceBroadcastReceiver`).
2. Sincronização periódica do GTFS (WorkManager) e cache offline das linhas
   acompanhadas.
3. Backend próprio (`busones`) para snapshots por linha, tiles próprios e ETA
   em faixa honesta (fase 3 do plano do busones).
4. Publicação: política de privacidade, ficha da Play Store, assinatura e
   versionamento; e deploy da PWA (Worker + domínio) quando você quiser.

## Licença

Código GPL-3.0-or-later (veja `LICENSE`). Dados: SMTR/Prefeitura do Rio
(CC BY 4.0); mapa: © colaboradores do OpenStreetMap. Projeto independente,
sem vínculo com a Prefeitura.
