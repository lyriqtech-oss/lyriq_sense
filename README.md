# Lyriq Sense

Aplicativo Android nativo para descoberta e monitoramento de sensores acessíveis pelas APIs públicas do Android. Projeto inicial para Galaxy S24 FE com Android 16 (API 36).

## Estado atual

- Lista dinâmica do SensorManager, incluindo sensores do fabricante expostos ao aplicativo.
- Leitura em tempo real ao selecionar um sensor, com valores, precisão e frequência efetiva.
- Metadados de fabricante, resolução, alcance, consumo, modo e atraso mínimo.
- Aquisição apenas enquanto a tela está ativa; sem transmissão ou coleta em segundo plano.
- Dados ausentes são apresentados como indisponíveis, sem simulação.

## Compilar

Abra o projeto no Android Studio com Android SDK 36 instalado e JDK 17. Execute a configuração `app` em um dispositivo Android 16. O Gradle Wrapper ainda não está incluído; use o Gradle do Android Studio ou gere o wrapper com `gradle wrapper --gradle-version 8.13`.

## Próximas etapas

Gravação de sessões e exportação, GPS/GNSS, câmera, áudio, conectividade, gráficos e sincronização multimodal. Cada fonte exigirá permissões e testes próprios em hardware real.
