# Estado de implementação — 15/12/2026

Legenda: **implementado** = código presente e build Android passou; **parcial** = somente parte do escopo; **pendente** = sem implementação. Nenhuma fonte foi validada em Galaxy S24 FE físico ou contra a VPS do usuário.

| Área do documento | Estado | O que existe / o que falta |
| --- | --- | --- |
| Descoberta SensorManager | Parcial | Lista dinâmica com controle persistente de leitura/envio por sensor, prévia numérica local dos sensores contínuos/on-change ligados na aba Sensores, detalhe de valores, frequência efetiva, gráfico do primeiro canal e unidades conhecidas; sensores contínuos/on-change e one-shot quando autorizados, frequências solicitadas 1–100 Hz. Faltam gestão robusta de perda/amostras, calibração e mais frequências. |
| Movimento e orientação | Parcial | Valores brutos, roll/pitch aproximados pelo acelerômetro e yaw/pitch/roll de rotation vector quando disponível. O usuário pode definir e limpar o zero relativo por tipo de sensor; a referência persiste no app e a orientação relativa é enviada por MQTT. Faltam calibração física dos sensores, fusão própria, filtros e referenciais de coordenadas. |
| Modelo 3D | Pendente | Sem visualizador, quaternion ou horizonte artificial. |
| GPS | Parcial | Posição, altitude, velocidade, direção, precisão, distância estimada, trajetória em memória e exportação GPX/KML. Trajeto recente persiste em CSV privado; falta mapa offline e gestão de múltiplos trajetos. |
| GNSS | Parcial | Status por satélite, SVID, constelação, azimute, elevação, C/N0, uso no fix; callbacks de medidas brutas e NMEA. Faltam campos completos, integridade e suporte verificado no S24 FE. |
| Câmera | Parcial | Descoberta/metadados Camera2 com faixas de FPS e capacidades RAW/manual anunciadas pelo hardware, prévia, foto JPEG, vídeo MP4 sem áudio com limites, alternância de câmera e exportação da última captura. Faltam RAW, controles manuais e análise de frames. Prévia JPEG com alvo até 20 fps via MQTT quando câmera e transmissão estão ativas; foto original e MP4 são transferidos em blocos MQTT com limite de 100 MB, sem retomada automática de transferência interrompida. |
| Microfone | Parcial | Captura opt-in de áudio PCM em memória para RMS, pico e seis bandas de frequência relativas (Goertzel com janela Hann), exibidas no app e enviadas como métricas MQTT. Há gravação local opcional de 10 s WAV e exportação; faltam FFT completa, espectrograma e sincronização. |
| Ambiente | Parcial | SensorManager descobre sensores ambientais disponíveis. Faltam painéis derivados, pressão/altitude de referência e calibração. |
| Bateria | Parcial | Capacidade, corrente, temperatura, tensão, potência estimada e estado de carga no diagnóstico periódico. Faltam histórico e alertas. Diagnóstico periódico a cada 10 s quando MQTT está ativo. |
| Wi-Fi | Parcial | Estado e dados da conexão autorizada (RSSI, frequência, link speed). Busca solicitada pelo usuário com contagem e RSSI agregados. Faltam canal, latência, detalhes locais das redes e histórico. SSID não é enviado ao MQTT. |
| Bluetooth | Parcial | Disponibilidade e estado com permissão. Busca BLE por 10 s com contagem e RSSI agregado. Faltam GATT, conexões externas e detalhes de dispositivos. |
| Rede móvel | Pendente | Tipo da rede de dados e sinal agregado RSRP/RSRQ/SINR da célula registrada com permissões. Faltam histórico e detalhes locais das células. |
| NFC | Parcial | Modo leitor com detecção de tags e tecnologias. Metadados NDEF (tipo e tamanho dos registros) disponíveis; faltam conteúdo local e exportação. ID da tag não é enviado. |
| UWB | Parcial | Hardware detectado por feature do Android; uso/ranging ainda não implementado. |
| Hardware e sistema | Parcial | Modelo, fabricante, API, ABIs, bateria, memória, armazenamento disponível, taxa da tela e estado térmico. Faltam diagnóstico de desempenho e histórico. |
| Toque e biometria | Pendente | Sem painel multitouch, sensores corporais externos ou Health Connect. |
| Engine, frequência, sincronização | Parcial | Listener simples, timestamps UTC/monotônico e fila MQTT limitada. Faltam providers, gestão de taxa, correlação temporal e perda por fonte. |
| Sessões | Parcial | CSV privado do sensor selecionado e GPS, exportável por SAF. Faltam perfis, marcadores, mídia, recuperação, reprodução e ZIP multimodal. |
| Gráficos/laboratório/calibração | Pendente | Painel web e app têm gráfico básico do primeiro canal, trajetória e sky plot GNSS; faltam instrumentos, gráficos científicos, 3D e centro de calibração. |
| Live/MQTT | Parcial | MQTT 5 TLS QoS 1, JSON e assinante para JSONL; há reconexão automática durante a sessão; há buffer SQLite limitado a 5.000 mensagens por destino para telemetria durante falhas MQTT, com replay QoS 1; faltam áudio bruto ou WebSocket/REST no app. Quadros e mídia não são persistidos para replay. |
| Site de monitoramento | Parcial | HTML estático abre offline e importa CSV/JSONL local; SSE/MQTT é opcional. Prévia JPEG remota com FPS efetivo exibido; reprodução local de WAV/MP4 exportados no painel. Sem MP4 ou áudio remoto ao vivo. |
| Automações e integração Lyriq | Pendente | Sem regras locais, Lyriq ID/Core/Agent Center, ROS ou demais integrações. |
| Segurança e testes | Parcial | Permissões sob demanda para captura, armazenamento privado e TLS. Build debug em CI. Faltam testes instrumentados, política de privacidade, revisão de segurança e validação física. |

## Validação necessária

1. Instalar o APK debug em um S24 FE com Android 16.
2. Conferir descoberta e aquisição de cada sensor existente e permissões negadas.
3. Testar GPS/GNSS ao ar livre e verificar medidas brutas/NMEA suportadas.
4. Testar câmera, microfone e NFC, início/parada e ciclo de vida.
5. Conectar a um broker MQTT 5 com TLS e comparar mensagens recebidas e perdas.
6. Configurar o dashboard somente atrás de autenticação HTTPS na VPS.
