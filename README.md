# Health-Traxk

**[Baixar o APK mais recente](https://github.com/ChrnX0/Health-Traxk/releases/download/latest-debug/Health-Traxk-debug.apk)** · [Versões e hashes (Releases)](https://github.com/ChrnX0/Health-Traxk/releases/tag/latest-debug) · [Brainstorm com 108 ideias](docs/brainstorm.md) · [Comparação com os concorrentes](docs/compatibilidade.md#meta-de-paridade)

App Android para acompanhar os dados da Xiaomi Smart Band 10. A tela Hoje reúne as métricas e mostra separadamente o estado da pulseira e da Conexão Saúde (Health Connect). O app acompanha o idioma do Android. No Android 13 ou posterior, escolha **Português (Brasil)** em **Configurações → Apps → Health-Traxk → Idioma**. Os recursos de interface e os nomes dos treinos têm tradução em PT-BR. Conteúdo recebido da pulseira, de outros apps ou de serviços externos pode chegar no idioma da origem.

Em **Hoje**, toque na faixa de status da pulseira para abrir o painel de sincronização, com fila visível de sincronização (downloads da Band, arquivos locais e lotes pendentes da Conexão Saúde), diagnóstico passo a passo da reconexão e estados do Bluetooth e da Conexão Saúde. **Tentar agora** continua disponível na faixa durante a reconexão. No resumo de saúde, uma pausa no gráfico indica um intervalo sem leituras. A pontuação do sono indica quando é estimada pelo app.

Em **Hoje → Escolher cartões do resumo**, você pode ordenar, ocultar ou voltar a mostrar os cartões principais de sono, coração, SpO₂, estresse e atividade. Isso altera a apresentação do resumo, mantendo os dados no histórico. Os cartões de padrões, recuperação, medições externas e metas permanecem visíveis.

## Saúde geral

A aba **Saúde** junta tudo o que o app sabe de você nas últimas 4 semanas, venha da pulseira, da balança, do medidor de pressão, do CPAP ou de outro app pela Conexão Saúde, em 11 áreas: sono, coração, pressão, respiração, movimento, condicionamento, peso e corpo, estresse e recuperação, glicose e temperatura, água e alimentação, e bem-estar. De cada uma ela diz se pede atenção, se mudou, se está dentro do que se recomenda a todo adulto ou se nada se destaca. **Mudou** só aparece quando a diferença para as 4 semanas anteriores é difícil de explicar pelo acaso, sempre com a margem dela. Dali sai também um relatório em PDF para levar ao médico, da aba inteira ou de uma área só, que você lê antes de compartilhar.

O que não pode esperar fica no alto com o que fazer: uma noite fora do seu normal, uma pressão muito alta, febre ou uma glicose muito baixa ou muito alta. O que falta aparece como falta, com o que traz o dado, e um tipo de dado novo entra sozinho. Um toque numa área abre a página dela, com cada número dia a dia, de onde ele veio e as fontes dos limites. Não há uma nota única nem diagnóstico.

## Sono e orientação

O app compara cada noite com o seu próprio normal: a faixa em que caem cerca de nove em cada dez noites das 6 semanas anteriores. Ela vale para tempo de sono, repouso, VFC, oxigênio e respiração, aparece a partir de 7 noites e é a mesma na Hoje, na tela Sono, na nota de recuperação, nos avisos e na pulseira. Cochilos, noites que o diário marca como atípicas e dias com um modo de vida ligado (doente, viagem ou plantão) ficam de fora. A hora em que você costuma dormir usa os 14 dias anteriores e pelo menos três noites. Para comparar duração, o app exige totais completos dos estágios. As observações locais funcionam sem chave de API, e é possível ativar uma **notificação matinal opcional** em **Configurações** após sincronizar uma nova noite.

Na linha do tempo, os estágios e as amostras com horário do arquivo da pulseira usam o mesmo eixo. A tela identifica o arquivo recebido da Band ou a importação do Mi Fitness, deixa lacunas visíveis e mostra como a VFC mudou ao longo da noite. Ela sai do tempo entre os batimentos, já sem o erro da própria pulseira, e só aparece quando há dados suficientes. Também estão disponíveis cobertura/confiança por noite, resumo de interrupções (despertares, fora do pulso e lacunas), histograma de SpO₂ com resumo acessível (TalkBack), FC por estágio, regularidade entre dias úteis e fim de semana, comparação das últimas 4 semanas com as 4 anteriores e de um mês com outro, sem as noites atípicas, diário matinal rápido (com tags de contexto como doença, viagem e mudança de turno), comparação das noites com e sem cada hábito, que só aponta uma diferença difícil de explicar pelo acaso, e ajuste manual reversível dos limites de sono (preservando o registro original).

Em **Leituras da noite** ficam a respiração de cada trecho de 5 minutos e, em teste, uma faixa que mostra em que partes da noite os batimentos têm sinais de pausas na respiração. Ela não dá um número de pausas, não serve para comparar noites e não é um exame do sono. Se o app lê também o seu CPAP, os eventos dele aparecem embaixo, na mesma linha do tempo.

Em **Hoje → Seu padrão**, compare o sono, a frequência cardíaca em repouso e a VFC da última noite com o seu normal. **Ver medições e referências** mostra os valores usados, a quantidade de dias e quando ainda faltam dados.

Nos detalhes de **Frequência cardíaca**, **Estresse** e **Oxigênio no sangue**, a cobertura mostra as horas com leituras e resume as origens registradas. Toque no gráfico para ver a contagem daquela hora. O histórico anterior à identificação de origem pode aparecer como **Origem indisponível** até que uma nova leitura substitua a antiga.

Nos **Treinos**, o detalhe mostra quanto o batimento cai em 1 minuto nos descansos e depois do fim do treino, comparação com o treino anterior semelhante do mesmo esporte e exportação GPX/TCX/FIT com **privacidade de rota configurável** (raio de corte no início/fim e zonas salvas no aparelho, fora do backup).

Em **Perguntar sobre esta noite**, escolha Claude, Gemini, Grok ou OpenAI, informe uma chave de API (opcionalmente salva com Android Keystore, fora do backup) e um modelo disponível na sua conta. Use **Conferir dados que serão enviados** para revisar ou editar a prévia, remover metadados de origem e conferir a estimativa de custo antes de consultar. O app registra apenas metadados locais de envio e envia a sessão selecionada e a pergunta quando você toca em **Enviar**. Por padrão, o relatório usa intervalos em segundos em relação ao início da noite.

O Perplexity recebe somente a pergunta digitada, para consultar fontes sem anexar a sessão. **Exportar relatório para Codex ou Antigravity** gera um arquivo Markdown com o JSON para abrir no seu workspace. A opção de incluir datas vale para o envio da sessão e para a exportação desse relatório.

Em **Configurações → Dados → Dados sincronizados**, há exclusão granular por categoria e período com a escolha de apagar também da Conexão Saúde o que este app enviou de sono e de treinos. As cópias já enviadas ao backup cifrado no Google Drive devem ser removidas separadamente. Em **Configurações → Conexão**, o histórico local registra as transições recentes de Bluetooth.

## Sincronização e conta Google

- **Dados da pulseira no Android.** Em **Configurações → Dados → Sincronização automática com a Conexão Saúde**, autorize as métricas e ative a sincronização. O Android pode publicar os dados já salvos mesmo com a interface fechada ou com a Band fora de alcance. Há uma tentativa ao salvar novos dados e uma checagem periódica, que o Android pode adiar conforme as condições do aparelho. Para continuar coletando da pulseira com a tela bloqueada, mantenha a conexão em segundo plano ativada.
- **Histórico recebido com atraso.** A fila local mantém a data dos novos arquivos da Band até confirmar o envio. A Conexão Saúde pode receber essas datas mesmo quando já houve uma sincronização mais recente. Para uma cópia antiga importada do Mi Fitness, use **Enviar todo o histórico**: ele vai do dia mais antigo ao mais novo, diz até onde já foi e, se o app fechar no meio, continua de onde parou. **Enviar**, ao lado de cada tipo de dado, faz o mesmo só com ele.
- **Horário e bateria da pulseira.** A sincronização da Band pode fazer uma tentativa adicional no horário e nos dias de despertar escolhidos em **Controle → Conexão e dados → Pulseira e conexão**. O Android pode adiar essa tentativa. Em bateria baixa, você pode limitar a transferência automática aos arquivos recentes. A sincronização manual continua disponível para todo o histórico.
- **Leituras de outros apps.** Se você autorizar as categorias na Conexão Saúde, o app lê 36 tipos de dados de outros apps e guarda uma cópia no aparelho, com a origem de cada registro. A tela Hoje mostra o peso e a pressão arterial recentes; **Dados → Conexão Saúde → Outros apps** mostra o resto, com histórico. O que for apagado no outro app some daqui na leitura seguinte. Essas medições aparecem como registros externos ao Health-Traxk. O peso é a exceção: o mais novo entre o medido e o digitado vale no perfil, no gasto em repouso e na pulseira.
- **Noites do CPAP.** Em **Controle → Conexão e dados → CPAP ResMed** há dois caminhos para as noites de um CPAP da ResMed, sem cartão de memória. O **AirSense 11** é lido direto por Bluetooth, sem conta e sem internet: você o pareia uma vez, pelo código que ele mostra na tela, e o app traz o que ele guardou, até um ano para trás, e depois cada noite nova. O outro caminho é a sua conta do app **myAir**, com o e-mail e a senha dele. O app mostra o tempo de uso, os eventos por hora, a hora de cada pausa na respiração, a máscara e o vazamento, numa página própria e ao lado do sono da pulseira. A chave do aparelho, o e-mail e a senha ficam cifrados no celular e não entram em backups; o e-mail e a senha vão só para a ResMed; as noites entram nos backups. Nenhum dos dois caminhos é oficial, e uma atualização da ResMed pode fechar qualquer um deles. O aparelho só conhece um celular por vez: depois de pareado aqui, ele deixa de falar por Bluetooth com o app myAir. Os termos da ResMed não preveem que outro app leia a conta, e ela pode suspendê-la. O app só lê, nunca manda uma ordem ao CPAP, mostra os números como a ResMed os dá e não avalia o tratamento. Da conta, ele conhece só o endereço das Américas. Nem um aparelho nem uma conta de verdade provaram a leitura ainda.
- **Balança e medidor de pressão da Omron.** Em **Controle → Conexão e dados**, as linhas **Balança Omron** (HBF-222T) e **Medidor de pressão Omron** (HEM-6232T) leem cada aparelho direto por Bluetooth, sem conta e sem internet: peso, gordura, músculo, gordura visceral, metabolismo basal e IMC, ou pressão e pulso com os avisos do medidor. O último peso vale no perfil, no gasto em repouso e na pulseira, e a pressão aparece em Hoje, mesmo com a Conexão Saúde desligada. Depois de pareado, cada um pode ser lido sem ninguém abrir o app: com **Ler sozinho depois de medir** ligado, o celular espera o aparelho chamar, também com o app fechado, e guarda a medida nova. Vem desligado, gasta um pouco da bateria do celular e das pilhas do aparelho, e pede o Android 12 ou mais novo. A página da pressão mostra a média de 7 dias ao lado do limite das diretrizes brasileiras (130/80), diz quantas medidas faltam para essa média valer e faz um relatório em PDF para levar ao médico; ela não é um diagnóstico. Dali também se começa uma semana de medidas, com três de manhã e três à noite por 4 a 6 dias: o app conta o que falta e, se a pessoa quiser, lembra na hora, no celular e na pulseira. A página do peso mostra a tendência das pesagens e quantos quilos são de gordura e de massa magra, e só diz que o peso caiu ou subiu quando a mudança passa do que a água do corpo faz sozinha. Com a Conexão Saúde ligada e as permissões dadas, o peso, a gordura, o metabolismo basal e a pressão também vão para lá, assim como o peso e a altura digitados no perfil, menos o que outro app já tiver gravado. Segundo os dois projetos abertos de onde vem o formato, cada aparelho só abre para um app por vez: depois de parear aqui, o OMRON connect para de recebê-lo, e para voltar é preciso parear de novo por lá. A chave do pareamento fica protegida no celular e não entra em backups; as medidas entram. O app nunca escreve na memória do aparelho. Quem preferir ficar com o OMRON connect pode ligar nele o envio para a Conexão Saúde. Nenhum aparelho de verdade provou a leitura ainda.
- **Backup no Google Drive.** Em **Configurações → Dados → Backup no Google Drive**, vincule uma conta e ative o backup automático com uma senha exclusiva. Quando chegam dados novos, sai uma cópia por dia pelo Wi-Fi. Depois de dois dias sem Wi-Fi, ela vai pelos dados móveis, menos em roaming. Um envio cortado no meio continua de onde parou. A cópia criptografada mais recente fica na área privada que o Drive reserva ao app. Em outro aparelho, vincule a mesma conta, selecione **Restaurar do Drive** e informe a senha antes de ativar um novo backup. Guarde essa senha para a restauração.
- **Cópias pelo Android.** Em **Configurações → Dados → Opções de backup do Android**, a Conexão Saúde pode oferecer exportação agendada, dependendo da versão do sistema. O botão **Criar backup** salva um ZIP completo sem senha usando o seletor de arquivos. Escolha uma pasta privada para essa cópia. [Como gerenciar os dados da Conexão Saúde](https://support.google.com/android/answer/12990553?hl=pt-BR)

As cópias atuais incluem as preferências dos dias de sincronização e do resumo matinal. Ao restaurá-las, use uma versão do Health-Traxk que aceite o formato 3; versões anteriores não conseguem abrir esse formato.

### Ativar o Drive para uma distribuição

No projeto Google Cloud da distribuição, habilite a API do Google Drive, configure a tela de consentimento e registre um cliente OAuth do tipo Android com o nome do pacote e o SHA-1 do certificado do APK. Para o APK de teste, o pacote é `com.healthtraxk.app.debug`. Use `apksigner verify --print-certs` no APK para conferir o SHA-1. Se o projeto estiver em modo de teste, inclua as contas que terão acesso. O app solicita o escopo `drive.appdata` e usa os Serviços do Google Play para obter autorização no aparelho. [Configuração oficial do OAuth no Android](https://developer.android.com/identity/authorization)

## Atualizações

Instalado uma vez, o app se atualiza pelas Releases deste repositório. Uma vez por dia ele pergunta ao GitHub qual é a versão mais nova e, quando há uma, **Hoje** conta o que ela muda e oferece **Atualizar**. Um toque baixa o APK, confere a soma SHA-256, o pacote, a versão e a assinatura, e o entrega ao Android. Seus dados ficam. Na primeira vez o Android pede que você permita ao app instalar atualizações, e pode pedir a sua confirmação. Com um treino em andamento ou um arquivo indo para a pulseira, a atualização espera.

Em **Controle → O aplicativo → Atualizações** ficam a versão instalada, a procura na hora, tudo o que a nova versão muda e o botão que desliga a procura diária. Se o Android não deixar o app instalar, **Baixar pelo navegador** leva ao mesmo arquivo. Um APK compilado por você não procura atualizações.

## Testar no celular

1. Instale o APK de desenvolvimento e mantenha o firmware original da pulseira.
2. Faça o pareamento inicial no Mi Fitness e use o importador local de registros de configuração do app para vincular a pulseira. Trate o arquivo de pareamento como credencial e mantenha-o no celular. Feche o Mi Fitness antes de testar a primeira sincronização.
3. Autorize o Bluetooth e a execução em segundo plano durante a configuração. Abra **Configurações → Conexão Saúde**, conceda as permissões desejadas e ative a exportação. A leitura de peso é opcional. Com ela, a tela Hoje mostra a leitura recente e a origem, e o último peso medido passa a valer no perfil e na pulseira, até você digitar outro.
4. Para avaliar a cobertura, ative na pulseira ou no Mi Fitness a frequência cardíaca a cada minuto, o sono avançado, a respiração durante o sono, o estresse e a SpO₂ ao longo do dia. A autonomia depende da configuração.

## Automações

Em **Configurações → Dados → Automações de sincronização**, ative o Tasker ou configure um webhook HTTPS, por exemplo do Home Assistant. Uma sincronização concluída com arquivos novos dispara a ação `com.healthtraxk.app.BAND_SYNCED` no Tasker. O webhook recebe um POST com o evento `band_sync_completed`, um identificador para deduplicação e o horário UTC. As medições ficam no app.

## Compilar e testar

Use JDK 17, Android SDK 37.1 e Node.js 22 com npm. O primeiro comando gera os pacotes da pulseira que serão incorporados ao APK.

```bash
bash tools/build-band-apps.sh
./gradlew :protocol:test :app:assembleDebug
```

O APK de desenvolvimento fica em `app/build/outputs/apk/debug/`. O das Releases sai de `./gradlew :app:assemblePublished`: é o mesmo app sem depuração, que abre mais rápido porque o Android só compila apps assim. Um instala por cima do outro e os dados ficam. As métricas ficam no aparelho. O app envia dados à Conexão Saúde quando a integração está ativada e a permissão existe. O peso de outras fontes é consultado com permissão e exibido com a origem, sem voltar para a Conexão Saúde; a pulseira recebe o que vale no perfil. O atualizador do projeto original deu lugar ao daqui, que só lê as Releases deste repositório.

No Windows, execute o script dos miniapps com o Git Bash e use `gradlew.bat` no PowerShell. Configure `JAVA_HOME` para um JDK 17 e `ANDROID_HOME` para o SDK, ou informe o caminho do SDK em `local.properties`. O arquivo `local.properties` é específico do computador e não entra no Git.

## Validar com hardware

- Sem o app aberto, saia do alcance e volte. Confira a retomada da sincronização e os horários na tela Hoje.
- Interrompa uma transferência de histórico e volte ao alcance. Confira no diagnóstico quantos arquivos anteriores já estavam salvos e se os registros de hoje foram atualizados.
- Sincronize uma noite de sono e um treino duas vezes. Confira que as sessões e amostras não duplicaram.
- Revogue a permissão durante um teste e conceda novamente. Confira que a falha não avança o último horário bem-sucedido e que os dados pendentes podem ser enviados.
- Com dados recém-coletados, saia da interface ou reinicie o celular. Confira se o Android publica os dados salvos depois que agendar a tarefa com a permissão ativa.
- Meça a autonomia e verifique a cobertura das métricas com monitoramento intenso no seu firmware.

### Se a pulseira desconectar com frequência

Faça dois testes com o Mi Fitness parado, primeiro com o Health-Traxk em Hoje e depois com a tela bloqueada. Observe se a conexão volta sozinha, se o último horário de sincronização é preservado e se a queda coincide com um treino, a tela bloqueada ou a distância. Se persistir, os registros de **Configurações → Diagnóstico e desenvolvedor** permitem localizar o ponto da queda. Compartilhe apenas o trecho da conexão e evite incluir a chave ou o ZIP do Mi Fitness.

## Licença

O Health-Traxk é distribuído sob a [GNU GPL versão 3](LICENSE) (`GPL-3.0-only`), com uma permissão adicional para a biblioteca do Google Play usada no backup do Drive. Quem distribuir o app, modificado ou não, precisa oferecer o código-fonte sob a mesma licença. O [NOTICE](NOTICE) traz a permissão adicional e as licenças de terceiros. As versões publicadas antes dessa mudança continuam sob a licença MIT.

## Créditos

Baseado no OpenMemeBand, sob [licença MIT](docs/licenses/openmemeband-MIT.txt), no commit `84c1ec429bb6f1fe155006b85915438c65a2af3b`. O código reutilizado inclui protocolo Bluetooth, parsers, armazenamento local, interface Android e a integração original de exportação. [Projeto original](https://github.com/TouchTechClub/openmemeband/tree/84c1ec429bb6f1fe155006b85915438c65a2af3b)
