# Estado de implementação — 15/12/2026

Legenda: **implementado** = código presente e build Android passou; **parcial** = somente parte do escopo; **pendente** = sem implementação. Nenhuma fonte foi validada em Galaxy S24 FE físico ou contra a VPS do usuário.

| Área do documento | Estado | O que existe / o que falta |
| --- | --- | --- |
| Descoberta SensorManager | Parcial | Lista dinâmica e leitura de sensores contínuos/on-change. Faltam sensores one-shot, frequência configurável, taxa efetiva robusta, unidade e calibração. |
| Movimento e orientação | Parcial | Valores brutos dos sensores detectados. Faltam fusão, roll/pitch/yaw, filtros, referência e coordenadas. |
| Modelo 3D | Pendente | Sem visualizador, quaternion ou horizonte artificial. |
| GPS | Parcial | Posição, altitude, velocidade, direção e precisão com permissão. Faltam trajetória, distância, mapa e exportação GPX/KML. |
| GNSS | Parcial | Status por satélite, SVID, constelação, azimute, elevação, C/N0, uso no fix; callbacks de medidas brutas e NMEA. Faltam sky plot, campos completos, integridade e suporte verificado no S24 FE. |
| Câmera | Parcial | Descoberta/metadados Camera2, prévia e foto JPEG via CameraX. Faltam vídeo, RAW, controles manuais, análise de frames e exportação. Nenhum frame/foto é enviado por MQTT. |
| Microfone | Parcial | Captura opt-in de áudio PCM em memória para RMS e pico relativos; MQTT só envia métricas. Faltam WAV/PCM exportável, FFT, espectrograma, gravação e sincronização. |
| Ambiente | Parcial | SensorManager descobre sensores ambientais disponíveis. Faltam painéis derivados, pressão/altitude de referência e calibração. |
| Bateria | Parcial | Capacidade e corrente via BatteryManager no diagnóstico. Faltam temperatura, histórico, potência, alertas e amostragem periódica. |
| Wi-Fi | Parcial | Estado e dados da conexão autorizada (RSSI, frequência, link speed). Faltam varredura, canal, latência e histórico. SSID não é enviado ao MQTT. |
| Bluetooth | Parcial | Disponibilidade e estado com permissão. Faltam scan BLE, pares, GATT e dispositivos externos. |
| Rede móvel | Pendente | Sem TelephonyManager/células/RSRP/RSRQ/SINR. |
| NFC | Parcial | Modo leitor com detecção de tags e tecnologias. Faltam NDEF e exportação; ID da tag não é enviado. |
| UWB | Pendente | Sem descoberta/uso. |
| Hardware e sistema | Parcial | Modelo, fabricante, API, ABIs e bateria. Faltam memória, armazenamento, tela, térmico e diagnóstico de desempenho. |
| Toque e biometria | Pendente | Sem painel multitouch, sensores corporais externos ou Health Connect. |
| Engine, frequência, sincronização | Parcial | Listener simples, timestamps UTC/monotônico e fila MQTT limitada. Faltam providers, gestão de taxa, correlação temporal e perda por fonte. |
| Sessões | Parcial | CSV privado do sensor selecionado e GPS, exportável por SAF. Faltam perfis, marcadores, mídia, recuperação, reprodução e ZIP multimodal. |
| Gráficos/laboratório/calibração | Pendente | Painel web tem gráfico básico do primeiro canal; o app ainda não possui instrumentos, gráficos científicos nem centro de calibração. |
| Live/MQTT | Parcial | MQTT 5 TLS QoS 1, JSON e assinante para JSONL; não há reconexão persistente, buffer durável, vídeo/áudio bruto ou WebSocket/REST no app. |
| Site de monitoramento | Parcial | Painel local com SSE mostrando mensagens MQTT recebidas. Sem hospedagem/configuração na VPS, autenticação própria, vídeo ou áudio remoto. |
| Automações e integração Lyriq | Pendente | Sem regras locais, Lyriq ID/Core/Agent Center, ROS ou demais integrações. |
| Segurança e testes | Parcial | Permissões sob demanda para captura, armazenamento privado e TLS. Build debug em CI. Faltam testes instrumentados, política de privacidade, revisão de segurança e validação física. |

## Validação necessária

1. Instalar o APK debug em um S24 FE com Android 16.
2. Conferir descoberta e aquisição de cada sensor existente e permissões negadas.
3. Testar GPS/GNSS ao ar livre e verificar medidas brutas/NMEA suportadas.
4. Testar câmera, microfone e NFC, início/parada e ciclo de vida.
5. Conectar a um broker MQTT 5 com TLS e comparar mensagens recebidas e perdas.
6. Configurar o dashboard somente atrás de autenticação HTTPS na VPS.
