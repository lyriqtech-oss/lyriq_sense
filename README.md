# Lyriq Sense

Aplicativo Android nativo para descoberta e monitoramento de sensores acessíveis pelas APIs públicas do Android. Projeto em desenvolvimento para Galaxy S24 FE com Android 16 (API 36).

## Implementado

- Descoberta dinâmica do SensorManager, incluindo sensores do fabricante expostos ao aplicativo.
- Leitura do sensor selecionado com valores, precisão e frequência efetiva.
- GPS em tempo real, quando autorizado e disponível, com latitude, longitude, altitude, velocidade e precisão.\n- Publicação MQTT 5 com TLS dos sensores contínuos, GPS, satélites GNSS, medições GNSS brutas/NMEA e metadados de hardware, enquanto o app está aberto.
- Contagem de satélites GNSS visíveis e usados na posição; mensagens por satélite com SVID, constelação, azimute, elevação e C/N0.\n- Descoberta de câmeras via Camera2, prévia, fotografia JPEG e vídeo MP4 sem áudio via CameraX; mídia permanece privada no aparelho até exportação pelo seletor Android.\n- Nível RMS/pico relativo do microfone com autorização explícita, leitura de tags NFC, status Bluetooth e detalhes da conexão Wi-Fi autorizados, bateria e identificação do aparelho.
- Sessões CSV em armazenamento privado do aplicativo com amostras do sensor selecionado e posições GPS.
- Exportação de sessões finalizadas por meio do seletor de arquivos do Android.

A leitura ocorre com a tela ativa. Ao sair do aplicativo, a gravação é finalizada. A transmissão remota ocorre somente depois de tocar em Conectar e transmitir; não há coleta em segundo plano. Sensores de disparo único são identificados, mas ainda não são lidos nesta etapa. O CSV contém timestamps UTC e monotônico; sua correlação de precisão ainda não foi validada. O usuário controla a permissão de localização.

## Funcionamento offline

O app inicia sem login, servidor ou internet. O trajeto GPS recente é salvo em CSV privado e recuperado ao reabrir; pode ser apagado pelo botão Limpar trajeto local. SensorManager, GPS/GNSS, câmera, microfone, NFC, sessões CSV e exportações funcionam localmente, conforme as permissões e o hardware disponíveis. A transmissão MQTT fica desligada até você tocar em **Transmitir só por 4G/5G**. O app solicita uma rede celular, verifica se o tipo de dados é LTE (4G) ou NR (5G) com a permissão de telefone e vincula os sockets do processo a ela enquanto transmite. Se o tipo mudar para 2G/3G ou a rede móvel cair, o MQTT para sem usar Wi-Fi como substituto. Isso usa a franquia de dados móveis.

O painel `server/dashboard.html` pode ser aberto diretamente no navegador, como arquivo local, sem instalar ou iniciar o servidor. Use **Abrir CSV ou JSONL** para visualizar sessões exportadas do app ou arquivos recebidos anteriormente. O navegador lê o arquivo escolhido apenas na própria máquina. Sem conexão com o telefone, não existe prévia remota ao vivo; os dados mostrados são os dados reais do arquivo.

## Painel de sensores no aplicativo

A interface escura usa uma área de destaque com status do dispositivo, navegação compacta e cartões com estado visível. A aba Módulos separa câmera, prévia, microfone, conectividade, NFC e sistema. A aba MQTT separa a configuração do broker dos indicadores de transmissão. A interface organiza o app nas abas **Sensores**, **GPS**, **Módulos**, **MQTT** e **Sessões**. Em Sensores, busque pelo nome ou tipo e filtre entre todos, ligados e desligados. A lista mostra todos os sensores expostos pelo Android. Cada cartão de sensor contínuo ou sob alteração mostra até três valores ao vivo enquanto a aba Sensores está aberta, mesmo sem internet. Sensores de disparo único aguardam a abertura da leitura. Toque em **Ver leitura** para abrir todos os valores, unidade, frequência efetiva e gráfico local do primeiro canal. **Ligar/Desligar** controla a leitura e publicação MQTT daquele sensor; a escolha fica salva no aparelho. **Mostrar/Ocultar detalhes dos sensores** altera apenas a apresentação dos metadados. GPS, GNSS, câmera, microfone e NFC têm controles próprios. Desligar um sensor da lista não desliga esses módulos separados.

## Referência de inclinação

Selecione o acelerômetro ou um sensor de vetor de rotação na lista. Mantenha o aparelho parado na posição desejada e toque em **Definir posição atual como zero**. O app salva a referência separadamente para cada tipo de sensor, exibe os ângulos relativos e publica `orientation` via MQTT com `reference_set` e `[yaw, pitch, roll]` em graus (`yaw` é `null` para o acelerômetro). **Limpar referência** restaura a leitura sem zero relativo. Isso ajusta o referencial de exibição, não recalibra os componentes físicos do telefone nem corrige a bússola.

## MQTT para VPS

Na tela **Transmissão MQTT**, informe o domínio do broker, porta TLS (padrão 8883), tópico base e credenciais. Toque em **Transmitir só por 4G/5G**. O app publica todos os sensores contínuos e de alteração disponíveis em `<tópico>/sensor` e posições GPS autorizadas em `<tópico>/gps`; os tópicos adicionais incluem `gnss`, `gnss_raw`, `nmea`, `audio`, `nfc`, `camera`, `camera_event`, `connectivity` e `device`, em JSON UTF-8. Mensagens de sensor/GPS/GNSS incluem `schema`, `device_id`, `utc_ms`, `elapsed_ns`, `source`, `name`, `values` e `accuracy`. Mensagens dos outros módulos usam o objeto `data`. Com a câmera aberta e MQTT ativo, a prévia publica quadros JPEG comprimidos até 20 fps, 400 px de largura, em `<tópico>/camera_frame`. O assinante salva esses quadros em `data/camera/AAAA-MM-DD/<device_id>/`. Fotos JPEG e vídeos MP4 concluídos são enviados em pacotes MQTT de até 24 KB quando a conexão está ativa, com SHA-256 e limite de 100 MB; os botões permitem reenvio manual. Uma interrupção cancela o envio e exige reenvio. O assinante reconstrói arquivos em `data/camera/AAAA-MM-DD/<device_id>/`. O microfone publica RMS e pico relativos, sem áudio bruto. Um botão grava 10 segundos em WAV privado para teste e exportação local. O status de Wi-Fi não envia SSID e a leitura NFC não envia o identificador da tag. Valores não disponíveis no GPS aparecem como `null`. QoS 1 pode produzir duplicatas; use `device_id` e timestamps para deduplicar no servidor.

O broker precisa aceitar MQTT 5 com TLS e certificado confiável para o domínio usado no app. Não desative a verificação do certificado. O app não salva credenciais; é preciso informá-las novamente ao iniciar. A transmissão para ao sair da tela. O cliente MQTT tenta reconectar enquanto a transmissão permanece ativa e a rede celular está disponível. Ao perder o 4G/5G, aguarda seu retorno sem trocar para Wi-Fi. A fila de rede tem 256 mensagens. A telemetria gerada durante desconexões temporárias do broker ou excesso da fila é guardada em SQLite privado, limitada às 5.000 mensagens mais recentes por destino e reenviada com QoS 1 após reconexão. Dados mais antigos podem ser removidos ao atingir o limite; quadros da câmera e blocos de mídia não são guardados. Ao perder a rede celular, a coleta MQTT é suspensa; é preciso manter a sessão ativa para continuar produzindo telemetria. O painel mostra a taxa real de quadros recebidos. Quadros JPEG maiores que 48 KB são descartados. Uma prévia contínua pode consumir centenas de MB por hora e ocupar espaço na VPS. O CSV local continua sendo um mecanismo separado.

MQTT transporta mensagens, não cria arquivos automaticamente na VPS. Para gravá-las, execute o assinante em `server/mqtt_capture.py` na VPS:

```sh
python3 -m venv .venv
.venv/bin/pip install 'paho-mqtt>=2,<3'
export SENSE_MQTT_HOST='mqtt.seudominio.com'
export SENSE_MQTT_USER='usuario_de_leitura'
export SENSE_MQTT_PASSWORD='senha'
export SENSE_MQTT_TOPIC='lyriq/sense'
export SENSE_OUTPUT_DIR='./data'
.venv/bin/python server/mqtt_capture.py
```

Ele assina `<tópico>/+` e cria arquivos JSONL diários por conexão, sob `SENSE_OUTPUT_DIR`. Configure usuários e ACLs distintos para publicação no Android e leitura no assinante; proteja as variáveis de ambiente e restrinja o acesso ao diretório. Para uso contínuo, execute o assinante via systemd ou outro supervisor. A instalação/configuração do broker e do assinante na sua VPS ainda depende do domínio e do acesso ao servidor.

## Painel web de testes

Para monitoramento remoto opcional, na VPS o arquivo `server/dashboard.py` assina os tópicos MQTT e serve `server/dashboard.html` por SSE. Configure as mesmas variáveis `SENSE_MQTT_HOST`, `SENSE_MQTT_PORT`, `SENSE_MQTT_USER`, `SENSE_MQTT_PASSWORD` e `SENSE_MQTT_TOPIC` do assinante acima, depois execute:

```sh
.venv/bin/python server/dashboard.py
```

Abra `http://127.0.0.1:8080` na própria VPS (ou por túnel SSH). O servidor escuta somente em loopback por padrão. Para acesso público, instale um proxy reverso com HTTPS e autenticação antes de alterar `SENSE_WEB_HOST`. Não exponha a porta 8080 diretamente na internet: posição e leituras podem revelar informações sensíveis. O painel mostra apenas mensagens recebidas; a câmera mostra os quadros JPEG recebidos, sem áudio; o arquivo MP4 não é transmitido, e o microfone mostra somente nível relativo.

Veja [docs/STATUS.md](docs/STATUS.md) para a matriz de módulos implementados, parciais e pendentes.

## Compilar

Abra o projeto no Android Studio com Android SDK 36 e JDK 17. Execute a configuração `app` no dispositivo. O Gradle Wrapper ainda não está incluído; use Gradle 8.13 do ambiente ou gere o wrapper com `gradle wrapper --gradle-version 8.13`.

O build debug passou no GitHub Actions em 15/12/2026 (Android SDK 36). O APK está no artefato `lyriq-sense-debug` do workflow. Ainda não houve teste em um Galaxy S24 FE físico.

## Próximas etapas na ordem do escopo

Mapa offline, persistência de trajetos, FFT, GATT, NDEF, UWB, sessões multimodais, gráficos avançados e reprodução. Diagnósticos iniciais não equivalem aos módulos completos do documento. Cada módulo será acrescentado conforme as capacidades reais do dispositivo.
