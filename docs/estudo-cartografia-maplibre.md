# MAP-001.1 — Estudo Técnico Cartográfico, PoC MapLibre Native e Integração OSRM

**Base analisada:** `main` (`65b930b`, pós-PR #52 / `MAP-001.0`).  
**Objetivo:** avaliar a infraestrutura cartográfica definitiva do FairGo mediante estudo comparativo, verificação de compatibilidade na toolchain vigente, PoC isolada e estudo de fornecedores de tiles e roteamento OSRM.

---

## 1. Linha de base atual (`MAP-001.0` — PR #52)

A central offline do `apps/driver` utiliza **Leaflet 1.9.4** (BSD-2-Clause) empacotado em `apps/driver/android/app/src/main/assets/map/` e renderizado em `android.webkit.WebView` via `PlatformView` (`DriverMap.java`, viewType `br.fairgo.driver/map`), comunicando-se com o Flutter por `MethodChannel`. Os blocos raster são obtidos sob demanda de `https://tile.openstreetmap.org/{z}/{x}/{y}.png` (ODbL, serviço comunitário sem SLA).

Essa arquitetura atendeu à homologação inicial sem chaves comerciais e com zero dependências extras no `pubspec.yaml`, mas possui limitações estruturais para evolução do produto (navegação em tempo real, rotação contínua de câmera com rumo do veículo, desenho eficiente de rotas/polilinhas e independência de WebView).

---

## 2. Comparativo: Leaflet vs MapLibre GL JS vs MapLibre Native

| Critério | Leaflet 1.9.4 (WebView) | MapLibre GL JS (WebView) | MapLibre Native Android SDK |
|---|---|---|---|
| **Motor de renderização** | DOM/HTML5 Canvas em WebView | WebGL em WebView | C++ nativo com OpenGL ES / Vulkan |
| **Formato padrão de tiles** | Raster (PNG/JPEG) | Vetorial (MVT/PBF, PMTiles) | Vetorial (MVT/PBF, PMTiles nativo >= 11.7.0) |
| **Fluidez (pan/zoom/rotação)** | Boa em 2D simples; sem rotação nativa de mapa | Alta em WebGL, sujeita a overhead de WebView | Nativa (60 fps), com rotação, inclinação (tilt) e câmera suave |
| **Consumo de memória** | Processo WebView Chromium (~60–120 MB adicionais) | WebView + contexto WebGL + parsing JS | Processo nativo único sem WebView; menor sobrecarga de IPC |
| **Personalização visual** | Limitada ao estilo dos rasters recebidos | Completa via Style JSON em runtime (tema escuro/claro) | Completa via Style JSON em runtime e camadas GeoJSON/Symbol/Circle |
| **Offline / cache** | Cache HTTP da WebView; sem empacotamento vetorial nativo | Cache HTTP/Cache API na WebView | Suporte nativo a regiões offline (MBTiles/SQLite) e `pmtiles://` |
| **Impacto no tamanho do APK** | Mínimo (~150 KB de assets HTML/JS/CSS) | Moderado (~1–2 MB de bundle JS/CSS) | Significativo (bibliotecas nativas C++ `.so` por ABI) |
| **Reuso entre superfícies** | Alto (HTML/JS reutilizável no painel Admin Web) | Alto (Style JSON e GL JS reutilizáveis na Web) | Style JSON reutilizável; SDK específico Android/iOS |
| **Licença** | BSD-2-Clause | BSD-3-Clause | BSD-2-Clause |

---

## 3. Avaliação dos pacotes Flutter (`maplibre` vs `maplibre_gl` vs `PlatformView` direto)

Compatibilidade verificada contra a toolchain fixada do projeto em `65b930b`:
- **Flutter:** `3.50.1` | **Dart:** `3.14.0`
- **Java (Android):** `JavaVersion.VERSION_17` (CI em `temurin` `17`)
- **Gradle:** `9.5.0` | **AGP:** `9.3.1` | **Android `minSdk`:** `29` (API 29) | **ABI alvo:** `arm64-v8a`

| Opção avaliada | Versão analisada (pub.dev / Maven) | Requisitos declarados | Compatibilidade com toolchain atual (`65b930b`) | Parecer para PoC e curto prazo |
|---|---|---|---|---|
| **`maplibre`** | `0.4.1` | Dart `^3.13.0`, Flutter `>=3.47.0`, Android `minSdk 24`, **JDK 21** (bindings JNI/jnigen) | **Incompatível sem alterar stack:** exige JDK 21 no Android; API ainda em `0.4.x` | Rejeitado para PoC sem alteração de JDK |
| **`maplibre_gl`** | `0.28.1` | Dart `>=3.12.0`, Flutter `>=3.44.0`, Android `minSdk 24`, **JDK 21** | **Incompatível sem alterar stack:** exige JDK 21 no Android; acopla Pigeon (`29.1.0`) | Rejeitado para PoC sem alteração de JDK |
| **SDK Nativo direto via `PlatformView`** (`org.maplibre.gl:android-sdk`) | `11.11.0` (Maven Central) | **Java 17+**, Android `minSdk 23+` (atende API 29), Gradle/AGP padrão | **100% compatível:** compila com JDK 17, Gradle 9.5.0, AGP 9.3.1 e `minSdk 29` sem alterar `pubspec.lock` | **Escolhido para a PoC isolada** |

---

## 4. PoC isolada implementada (`MAP-001.1`)

Para validar a viabilidade técnica sem afetar os fluxos existentes nem alterar a stack principal:
- **Preservação do Leaflet:** `DriverMap` mantém o `AndroidView` `br.fairgo.driver/map` (Leaflet) como padrão em todos os builds e testes do CI.
- **Ativação isolada:** a PoC só é ativada explicitamente com `--dart-define=FAIRGO_MAP_POC=maplibre`, renderizando `MapLibrePocMap` (`apps/driver/lib/features/central/maplibre_poc_map.dart`).
- **Nativo Android:** `DriverMapLibrePoc.java` registra o `PlatformView` `br.fairgo.driver/map_poc_maplibre` usando `org.maplibre.gl:android-sdk:11.11.0`, inicializa `MapLibre.getInstance(...)`, carrega o estilo vetorial aberto `https://tiles.openfreemap.org/styles/liberty`, posiciona a câmera inicial em São José dos Campos (`-23.19, -45.886`, zoom `13`), implementa `showFix` com `GeoJsonSource` + `CircleLayer` (`#1854df`, borda branca) e trata falhas de carregamento com `retryStyle`.
- **Testes automatizados:** `apps/driver/test/maplibre_poc_test.dart` valida `showFix`, recentralização e recuperação de falha de estilo em widget test com `MethodChannel` simulado.

---

## 5. Comparativo de desempenho, recursos e medições

> **Transparência sobre medições:** as medições de compilação, testes estáticos e tamanho do artefato APK ARM64 foram executadas nesta estação; medições dinâmicas de RAM, FPS, tempo de primeiro carregamento e fluidez de gestos dependem de execução física no **Samsung Galaxy S10e** (não disponível nesta sessão) e estão registradas como **não realizadas**.

| Dimensão | Leaflet (baseline `65b930b`) | MapLibre Native PoC (`11.11.0`) | Situação da evidência |
|---|---|---|---|
| **Compilação (`arm64-v8a`, JDK 17, AGP 9.3.1)** | Aprovada | Aprovada | **Medido** localmente (`flutter analyze` sem erros, 59/59 testes Flutter aprovados, APK ARM64 gerado) |
| **Tamanho do APK debug (`arm64-v8a`)** | Baseline sem `.so` do MapLibre (assets Leaflet ~150 KB; build isolado interrompido porque `DriverMapLibrePoc.java` já estava na árvore) | **125.358.936 bytes (~119,55 MiB)** totais; `lib/arm64-v8a/libmaplibre.so` = **11.591.520 bytes (~11,05 MiB)** (31.896.607 bytes em entradas `maplibre` no APK debug sem R8) | **Medido** no artefato `app-debug.apk` (`android-arm64`) |
| **Carregamento inicial (cold start)** | WebView + HTML/JS + tiles PNG | Inicialização OpenGL/C++ + Style JSON + PBF | **Não medido** em aparelho físico |
| **Uso de memória (RAM / RSS)** | Overhead de processo Chromium WebView | Processo único nativo + cache vetorial GL | **Não medido** em aparelho físico |
| **Gestos (pan, zoom, rotação, tilt)** | 2D fluido em zoom discreto/suave; sem rotação | 60 fps esperado; rotação e tilt nativos | **Não medido** em aparelho físico |
| **Personalização de tema** | Limitada ao tile raster OSM | Completa via Style JSON (inclusive tema escuro) | Verificado na API (`Style.Builder`) |

---

## 6. Fornecedores de tiles vetoriais, licenciamento, custos e hospedagem própria

| Solução | Modelo / Licença | Custos / Limites | Prós para o FairGo | Riscos / Restrições |
|---|---|---|---|---|
| **OpenFreeMap** | Estilo MIT / Dados OSM (ODbL) | Gratuito, sem API key | Ideal para PoC e homologação sem custo | Sem SLA comercial; limites para download offline em massa |
| **Protomaps (PMTiles)** | Código BSD / CC0; Dados OSM (ODbL) | Gratuito (paga apenas storage/CDN, ex: Cloudflare R2 / S3) | Arquivo único `.pmtiles` serverless; suportado nativamente no MapLibre Android >= 11.7.0 | Atualizações periódicas do recorte Brasil/SP exigem pipeline simples |
| **Martin (MapLibre)** | Open-source (MIT / Apache-2.0), Rust | Gratuito (infraestrutura própria) | Altíssima performance; serve PMTiles/MBTiles ou PostGIS direto | Exige operação de container/servidor próprio |
| **TileServer GL** | Open-source (BSD/MIT) | Gratuito (infraestrutura própria) | Serve tiles vetoriais e raster fallback | Maior consumo de RAM/CPU que Martin quando faz rasterização |
| **Stadia Maps** | Serviço gerenciado (API) | Free tier não-comercial; planos comerciais a partir de ~US$ 20/mês | Zero operação de infra; OpenMapTiles | Custo variável por tráfego/créditos em escala |
| **MapTiler** | Cloud + Server On-Prem (proprietário) | Free não-comercial; Flex ~US$ 30/mês; Enterprise custom | Ecossistema maduro e estilos prontos | Licenciamento comercial para uso em produção / on-prem |

**Avaliação para o FairGo:** para operação comercial regional inicial (São José dos Campos / Vale do Paraíba / SP), **Protomaps (PMTiles) hospedado em object storage próprio com CDN** ou servido via **Martin** elimina dependência de terceiros por requisição e garante previsibilidade de custo e conformidade com ODbL (atribuição obrigatória `© OpenStreetMap contributors`).

---

## 7. Estudo da futura integração OSRM (roteamento e distâncias)

O **OSRM (Open Source Routing Machine)** utiliza licença **BSD-2-Clause** (compatível com uso comercial sem abertura de código) e dados viários do OpenStreetMap (ODbL).

- **Arquitetura recomendada (sem expor OSRM diretamente ao app):**
  1. **Serviço interno atrás do backend Java/Spring Boot:** apenas o backend FairGo consulta o OSRM (`/route/v1/driving/{lon1},{lat1};{lon2},{lat2}?overview=full&geometries=polyline6`) para calcular distância efetiva, tempo estimado e geometria da rota.
  2. **Algoritmo MLD (Multi-Level Dijkstra):** pipeline `osrm-extract` → `osrm-partition` → `osrm-customize` sobre recorte regional `.osm.pbf` (ex: Sudeste/SP do Geofabrik), permitindo atualizações rápidas de malha e pesos viários em container Docker (`osrm/osrm-backend`).
  3. **Vínculo com regras de negócio futuras:** fornece base determinística no servidor para estimativa de tarifa ([regras de tarifas](regras-de-tarifas.md)), deslocamento até o passageiro e apuração de >50% do percurso em cancelamentos ([regras de cancelamento](regras-de-cancelamento.md)), além de devolver a geometria decodificada para renderização como camada `LineLayer` no MapLibre Native.
  4. **Escopo preservado:** nenhuma integração OSRM, corrida, rastreamento ou despacho é implementada nesta etapa.

---

## 8. Recomendação fundamentada

1. **Curto prazo (homologação atual):** **manter o Leaflet (`MAP-001.0`)** como padrão na central offline para não aumentar o tamanho do APK nem bloquear a homologação física imediata no Galaxy S10e, preservando o contrato atual.
2. **Médio/longo prazo (operação comercial, navegação e rotas):** **adotar MapLibre Native** com **tiles vetoriais próprios (Protomaps PMTiles / Martin)** e **OSRM self-hosted atrás do backend Java**.
3. **Estratégia de adoção no Flutter:** manter a camada `PlatformView` (`AndroidView` + `MethodChannel`) com `org.maplibre.gl:android-sdk` caso o projeto permaneça em JDK 17 no Android, ou avaliar a migração para o pacote `maplibre` quando o build Android e o CI forem explicitamente atualizados para JDK 21 (decisão que exige autorização própria).

### Decisão posterior — MAP-001.2

O responsável informou a aprovação da comparação no Galaxy S10e e autorizou MapLibre Native como padrão. A PR de consolidação elimina o renderizador Leaflet do APK e usa OpenFreeMap/Liberty. Os números de desempenho físico não foram fornecidos.
