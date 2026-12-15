# Lyriq Sense

Aplicativo Android nativo para descoberta e monitoramento de sensores acessíveis pelas APIs públicas do Android. Projeto em desenvolvimento para Galaxy S24 FE com Android 16 (API 36).

## Implementado

- Descoberta dinâmica do SensorManager, incluindo sensores do fabricante expostos ao aplicativo.
- Leitura do sensor selecionado com valores, precisão e frequência efetiva.
- GPS em tempo real, quando autorizado e disponível, com latitude, longitude, altitude, velocidade e precisão.
- Contagem de satélites GNSS visíveis e usados na posição.
- Sessões CSV em armazenamento privado do aplicativo com amostras do sensor selecionado e posições GPS.
- Exportação de sessões finalizadas por meio do seletor de arquivos do Android.

A leitura ocorre com a tela ativa. Ao sair do aplicativo, a gravação é finalizada. Não há transmissão remota nem coleta em segundo plano. Sensores de disparo único são identificados, mas ainda não são lidos nesta etapa. O CSV contém timestamps UTC e monotônico; sua correlação de precisão ainda não foi validada. O usuário controla a permissão de localização.

## Compilar

Abra o projeto no Android Studio com Android SDK 36 e JDK 17. Execute a configuração `app` no dispositivo. O Gradle Wrapper ainda não está incluído; use Gradle 8.13 do ambiente ou gere o wrapper com `gradle wrapper --gradle-version 8.13`.

Ainda não houve compilação nem teste no Galaxy S24 FE neste ambiente.

## Próximas etapas na ordem do escopo

GNSS detalhado (constelações, medições brutas, NMEA, sky plot), trajetória e formatos GPX/KML; câmera; áudio; sensores ambientais; bateria; conectividade; sessões multimodais; gráficos e reprodução. Cada módulo será acrescentado conforme as capacidades reais do dispositivo.
