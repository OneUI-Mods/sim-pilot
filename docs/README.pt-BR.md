# SIM Pilot

[![GitHub stars](https://img.shields.io/github/stars/OneUI-Mods/sim-pilot?style=flat-square&color=e0a500)](https://github.com/OneUI-Mods/sim-pilot/stargazers)
[![GitHub release downloads](https://img.shields.io/github/downloads/OneUI-Mods/sim-pilot/total?style=flat-square&color=007ec6)](https://github.com/OneUI-Mods/sim-pilot/releases)
[![GitHub release](https://img.shields.io/github/v/release/OneUI-Mods/sim-pilot?style=flat-square&color=2da44e)](https://github.com/OneUI-Mods/sim-pilot/releases/latest)
![One UI 7, 8, 9](https://img.shields.io/badge/One_UI-7%20%7C%208%20%7C%209-6750a4?style=flat-square)

[日本語](../README.md) | [English](../README.en.md) | [한국어](README.ko.md) | [简体中文](README.zh-CN.md) | [繁體中文](README.zh-TW.md) | [Русский](README.ru.md) | **Português (BR)** | [Bahasa Indonesia](README.id.md) | [Türkçe](README.tr.md) | [Español](README.es.md)

Gerencie separadamente os chips (SIMs) padrão para dados móveis, chamadas e mensagens em um dispositivo dual-SIM. Compare o sinal e a qualidade da conexão para alternar o SIM de dados automaticamente.

## Inicialização automática após reiniciar

Em **Configurações**, a opção **Iniciar automaticamente após a inicialização do dispositivo** vem ativada por padrão. Se você já a tiver desativado, essa preferência será mantida. Após a inicialização do dispositivo, o SIM Pilot retoma apenas o monitoramento e a restauração por Wi-Fi que estiverem ativados, sem alterar os interruptores dos recursos, as permissões nem as restrições na tela de bloqueio. Mesmo com a inicialização automática desativada, você pode retomar esses recursos abrindo o aplicativo.

## Principais recursos

- Alternância manual e alternância automática quando a qualidade da conexão cai.
- Ao conectar ao Wi-Fi, restaura o SIM preferido separadamente para dados móveis, chamadas e mensagens.
- Exibição de sinal, célula e qualidade de conexão por SIM (incluindo suporte de fallback para `SignalStrength` no Android 16 e One UI 7/8/9).
- Gerenciamento de planos de dados compatível com planos mensais, períodos personalizados, múltiplos pacotes adicionais e franquia restante informada manualmente.
- Supressão de alternância durante chamadas, além de proteções como verificações consecutivas, tempo de espera (cooldown), histerese, prevenção de ping-pong, backoff por candidato e retenção temporária após alternância manual.
- Verifica a qualidade real da conexão antes de uma alternância temporária, evitando trocas desnecessárias quando apenas o indicador de sinal cai. Se o sistema demorar para atualizar o resultado da validação de rede, o SIM Pilot executa sondagens limitadas e sem travamentos para testar a conectividade diretamente.
- Nos testes de velocidade, quando há dados suficientes, prioriza a taxa de transferência em regime estável, desconsiderando a latência inicial de conexão.
- **Modo de economia de energia (controle automático de 4G no estilo 5G Auto)**: usa apenas `ALLOWED_NETWORK_TYPES_REASON_POWER` via Shizuku / Sui sem sobrescrever o tipo de rede preferido do usuário (`REASON_USER`), restringindo e restaurando o 5G NR automaticamente no Wi-Fi, com a tela desligada (carência de 15 s), em deslocamento rápido (detecção de trocas de célula com retenção de 3 min) e com bateria fraca (≤20%, liberado em ≥25% ou durante recarga), com seleção de SIM alvo, proteção em chamadas e restauração automática garantida.
- Otimizações de bateria e consumo de dados: pausa do monitoramento com a tela desligada, redução de despertares desnecessários quando a alternância automática está desligada (modo somente restauração por Wi-Fi), redução da frequência de testes periódicos de velocidade, verificações do SIM alternativo e atualizações de rádio no modo de economia e em deslocamento rápido, intervalo de 5 minutos com supressão de gatilhos celulares em Wi-Fi estável e retomada automática após reinicialização do dispositivo ou atualização do app.
- Visualização e exportação de logs de diagnóstico armazenados localmente no dispositivo.
- As três telas **Início**, **Rádio** e **Configurações** usam Jetpack Compose e Material 3. Em **Configurações**, o **Material You** (ativado por padrão) adapta as cores do tema ao seu papel de parede usando Dynamic Color; ao desativá-lo, o tema azul padrão é restaurado.
- Em **Configurações** → **Licenças**, acesse uma única lista em tela cheia com o SIM Pilot e todas as bibliotecas de código aberto. É possível pesquisar por nome, licença ou ID e abrir qualquer item para ler o texto completo da licença ou copiá-lo para a área de transferência.
- **Suporte completo a 10 idiomas**: japonês, inglês, coreano, chinês simplificado, chinês tradicional, russo, português (Brasil), indonésio, turco e espanhol, com suporte à configuração de idioma por aplicativo do Android 13+ (`locales_config.xml`).

## Requisitos e configuração inicial

É necessário um dispositivo DSDV compatível com `arm64-v8a` executando Android 12 (API 31) ou superior, além do Shizuku ou Shizuku Plus. Há suporte ao Android 16 e One UI 7/8/9, e apenas os recursos com método de alternância compatível detectado no dispositivo são habilitados.

A versão estável `v1.12.2` tem como target SDK a API 37. Para manter o APK compacto, a compilação de lançamento usa redução de código com R8, remove recursos não utilizados e empacota apenas os 10 idiomas suportados (`en`, `ja`, `ko`, `zh-CN`, `zh-TW`, `ru`, `pt-BR`, `id`, `tr`, `es`).

1. Instale o APK pelo [OneUI Mods Manager](https://github.com/OneUI-Mods/OneUIModsManager) ou pelo [GitHub Releases](https://github.com/OneUI-Mods/sim-pilot/releases/latest).
2. Inicie o Shizuku e autorize o acesso do SIM Pilot.
3. Conceda as permissões de telefone e localização e, se necessário, remova o app da otimização de bateria.
4. Em **Configurações**, revise os critérios de qualidade, o comportamento ao conectar ao Wi-Fi e os planos de dados.
5. Ative **Alternar SIM de dados automaticamente**.

## Uso de dados e limitações

As medições de qualidade consomem dados de rede. O failover automático e os gatilhos celulares são pausados durante o uso de Wi-Fi, e o monitoramento e as medições de rede param enquanto a tela estiver desligada. A alternância ou a comparação pode causar uma breve interrupção na conexão. A alternância é suprimida durante chamadas, mas isso não garante funcionamento ininterrupto em todos os aplicativos de comunicação.

A contagem de franquia restante pelo sistema operacional pode ter atraso. Consulte sua operadora para faturamento e saldo exato e utilize a franquia restante manual se necessário. Mesmo com a restauração automática ativada, a alternância aguarda até que o Shizuku esteja em execução.

## Privacidade e desativação

Os logs de diagnóstico são armazenados localmente no dispositivo. Números de telefone, ICCID e IMEI não são registrados. Como os logs incluem nomes de operadoras, valores de sinal, identificadores de célula, consumo de dados e histórico de alternâncias, revise o conteúdo antes de compartilhá-los. A verificação de conectividade usa os endpoints de verificação de conexão do Android, e a medição de velocidade usa o Cloudflare Speed Test.

Para interromper a alternância automática, desative o interruptor correspondente. Se necessário, restaure manualmente os SIMs padrão de dados, chamadas e mensagens.

## Desenvolvimento e licença

Consulte o [guia do desenvolvedor (em japonês)](development.md) para instruções de compilação, arquitetura e validação, e o [ambiente de compilação](build-environment.md) para as versões das ferramentas utilizadas. Relate problemas em [Issues](https://github.com/OneUI-Mods/sim-pilot/issues), informando o modelo do dispositivo, as versões do sistema operacional e do app alvo e os passos para reproduzir.

O SIM Pilot tem todos os direitos reservados (**All rights reserved**), conforme descrito em [LICENSE](../LICENSE). A publicação do repositório não concede permissão de redistribuição. Para componentes de terceiros, consulte [THIRD_PARTY_NOTICES.md](../THIRD_PARTY_NOTICES.md).

[Catálogo de apps do OneUI Mods](https://github.com/OneUI-Mods)

## Apoie o desenvolvimento

Se este projeto é útil para você, considere apoiar meu trabalho pelo [GitHub Sponsors](https://github.com/sponsors/ryuya0124).

[![Apoie o desenvolvimento](https://img.shields.io/badge/Sponsor-EA4AAA?style=for-the-badge&logo=githubsponsors&logoColor=white)](https://github.com/sponsors/ryuya0124)
