# Execução das 108 ideias

A numeração acompanha o [brainstorm](brainstorm.md). **Em código** indica uma implementação disponível para teste no APK de desenvolvimento. **Parcial** indica que falta uma parte do comportamento proposto. **Pendente** indica que a função ainda precisa ser construída. **Externo** indica que o próximo resultado depende de hardware, serviço ou acesso fora do workspace. Uma linha só passa a validada em hardware após registrar modelo, firmware, Android e resultado no [roteiro de compatibilidade](compatibilidade.md#roteiro-de-validação).

| Ideia | Estado | Evidência ou critério que ainda falta |
| --- | --- | --- |
| 001 · Fila de sincronização | Em código | O painel distingue arquivos processados, arquivos salvos localmente e arquivos da Band com envio pendente. A confirmação à Band depende da gravação do arquivo bruto. |
| 002 · Retomada por arquivo | Em código | O ponto de retomada é persistido por arquivo anterior, com limite de 15 minutos, mesma pulseira e arquivo ainda presente no banco. Arquivos atuais são novamente solicitados. Falta validar a interrupção real no Android e na Band. |
| 003 · Reconciliação periódica | Em código | A coleta automática observa o estado conectado e há checagem periódica e reenvio de arquivos atrasados. A tela semanal e mensal lista dias anteriores sem registro local, sem presumir a causa. Falta validar o ciclo físico com a Band. |
| 004 · Diagnóstico da reconexão | Em código | O histórico distingue abertura do link, autenticação e queda após conectar. |
| 005 · Sincronização ao despertar | Em código | O Android agenda uma tentativa adicional no horário de despertar escolhido. A coleta depende da disponibilidade da pulseira. |
| 006 · Envio adaptado à bateria | Em código | A opção de bateria baixa limita a transferência automática aos arquivos recentes. A sincronização manual pode buscar o histórico. |
| 007 · Perfil de autonomia | Externo | Medir ciclos de carga equivalentes por perfil de sensores na Band física. |
| 008 · Histórico de conexão | Em código | O celular guarda a hora, a etapa e a duração de até vinte tentativas terminadas. |
| 009 · Recuperação automatizada | Em código | A preferência de conexão é preservada quando falta permissão Bluetooth e o app tenta retomar ao voltar à tela. As ações de conexão respeitam a diferença de permissões entre Android 10–11 e 12+. Falta testar reinício e revogação no aparelho. |
| 010 · Origem por valor | Parcial | As séries principais, o sono, as medições externas e os treinos identificam a origem: pulseira, exportação do Mi Fitness, arquivo de outro app ou sugestão confirmada. Medições avulsas e VO₂ máx. importados ainda não guardam a origem, porque isso exige mudar o banco. |
| 011 · Cobertura diária | Em código | Frequência cardíaca, estresse e SpO₂ têm cobertura horária e contagem de amostras. |
| 012 · Mapa por firmware | Em código | A página “O que a pulseira responde” registra, por modelo e firmware, cada recurso que respondeu ou recusou, com data, e o último registro de cada medida. Falta coletar em outras variantes. |
| 013 · Indicadores de qualidade | Em código | Lacunas e frações de cobertura aparecem em FC, estresse e SpO₂ por hora, em passos e calorias por hora lida e nas visões de semana e mês por dia com dados. |
| 014 · Correções reversíveis | Em código | O usuário marca um registro como sono principal, cochilo ou “não era sono”; a linha da pulseira não muda, as contas do app seguem a marca e um registro já enviado à Conexão Saúde é atualizado ou retirado. Falta conferir a retirada no aparelho. |
| 015 · Fuso do registro | Em código | A linha do tempo alterna entre o fuso salvo e o fuso vigente no celular; o PDF mantém o fuso salvo. Importações sem fuso usam o do celular na importação. As consultas diárias usam os dois limites locais do dia, inclusive em mudanças de horário. Falta validar em viagem. |
| 016 · Inspeção de amostras | Em código | Séries com valor e horário no toque, lista em texto por hora, dia ou estágio, e origem das leituras nos sinais vitais. |
| 017 · Comparação de fontes | Em código | Compara passos, frequência cardíaca ou sono de duas fontes no mesmo dia, hora a hora, e separa as horas com as duas, só com uma e sem nenhuma. As permissões de leitura são pedidas na própria tela, e nada do que é lido fica salvo. Falta validar no aparelho com outro app gravando na Conexão Saúde. |
| 018 · Auditoria de importação | Em código | Antes de gravar, a importação mostra registros válidos, pendentes, duplicados e incompatíveis por categoria, e só continua com confirmação. |
| 019 · Linha do tempo da noite | Em código | Estágios e amostras podem vir de arquivos diferentes da Band e compartilham o período da sessão; janelas de VFC aparecem quando disponíveis. A combinação ainda precisa de validação com a pulseira. |
| 020 · Cobertura da noite | Em código | O detalhe e o PDF mostram cobertura e origem por série ou informam a ausência de leituras. Cada série usa um arquivo, sem juntar arquivos sobrepostos; seleção testada com dados sintéticos. |
| 021 · Cochilos em contexto | Em código | Cochilos aparecem separados da sessão principal e podem contribuir para o total exibido no dia. |
| 022 · Ajuste de início e fim | Em código | Início e fim ajustáveis em passos de 5 minutos, com o original preservado. O horário ajustado vale em todo o app (`HealthStore.sleeps`): telas, widget, avisos, médias, relatórios, pulseira e Conexão Saúde, esta sob o mesmo identificador. Restaurar devolve o original a todos. |
| 023 · Diário rápido | Em código | O diário registra disposição, qualidade percebida independente e etiquetas de fatores. Falta conferir o tempo de preenchimento no aparelho. |
| 024 · Regularidade semanal | Em código | Com pelo menos três noites em cada grupo, a tela compara horários típicos de início, ponto médio e despertar nas últimas duas semanas, agrupados pelo dia de despertar. Há teste sintético; falta revisão em aparelho. |
| 025 · Rotina antes de dormir | Em código | Há lembrete optativo antes de dormir e comparação do horário em que o sono começou nos últimos 7 dias com os 7 anteriores. |
| 026 · Interrupções | Em código | São distintos os despertares, a saída da cama estimada, as lacunas e a retirada do pulso, para uma pulseira que a informe (2/78 e 2/79). Uma Band 10 não informa na hora: ela anota quando saiu do pulso num arquivo próprio (2/80), que o app busca depois de sincronizar. |
| 027 · Comparação de períodos | Em código | A comparação alinha o período selecionado a até quatro janelas anteriores e informa quantas noites sustentam os resultados. |
| 028 · Frequência em repouso habitual | Em código | A tela de padrões mostra referência pessoal e quantidade de dias com dados. |
| 029 · VFC em contexto | Em código | Tendências de RMSSD e janelas noturnas são exibidas quando os intervalos de pulso permitem. A tela consulta o arquivo associado ao registro de VFC; a apresentação ainda precisa ser verificada com dados da Band. |
| 030 · Distribuição noturna de SpO₂ | Em código | O detalhe agrupa amostras por faixa e mostra contagem e fração dos intervalos com leitura. |
| 031 · Frequência por estágio | Em código | A mediana usa amostras dentro dos limites de cada estágio. A contagem aparece junto ao valor. |
| 032 · Recuperação após treino | Em código | O treino mostra a queda da frequência cardíaca no primeiro e no segundo minuto quando há leituras depois do esforço. |
| 033 · Medição em repouso guiada | Em código | Há sessão guiada com cronômetro, postura e consistência das leituras, salva só com confirmação. |
| 034 · Alertas pessoais | Em código | Alertas locais opcionais de repouso alto, VFC baixa e noites curtas, só depois de 2, 3 ou 5 dias seguidos, uma vez por sequência e fora do horário silencioso. Os alertas da Band continuam separados. |
| 035 · Recuperação multifatorial | Em código | O usuário escolhe quais partes entram na nota de recuperação (sono, repouso e treino); a VFC é obrigatória e os pesos são redistribuídos. |
| 036 · PDF para consulta | Em código | O PDF tem sono, treinos um a um, leituras diárias, diário e contexto digitado; seções, campos e noites são escolhidos e o texto exato aparece antes de compartilhar. As páginas têm título, partes, datas em coluna e número. O documento é de texto, sem gráficos. |
| 037 · Resumo matinal local | Em código | A notificação privada reúne duração, cobertura de estágios e o seu normal quando há 7 noites para saber; a referência exclui noites atípicas e tem teste sintético. Falta conferir a notificação no aparelho. |
| 038 · Perguntas sobre histórico local | Parcial | Comparação local do sono em dias com e sem cada fator do diário, com treino e com caminhada registrada, com as noites usadas. São perguntas prontas; não há pergunta em linguagem natural respondida só no aparelho. |
| 039 · Experimentos de rotina | Em código | Um fator por vez é comparado com as noites de referência sem ele. Noites sem diário ficam fora, porque nelas o fator é desconhecido. O app não afirma causa. |
| 040 · Força da evidência | Em código | A comparação mostra contagens, variação das noites de cada grupo, avisa quando a diferença cabe nessa variação e lista outros fatores e fins de semana que também mudam entre os grupos. |
| 041 · Contexto atípico | Em código | As noites marcadas como atípicas permanecem no diário e ficam fora das referências e comparações de sono. |
| 042 · Memória revisável | Em código | Uma página reúne as referências aprendidas (sono, horário, VFC e repouso), as zonas, as correções e as dicas, e permite esquecer as escolhas de provedor. |
| 043 · Preferências de orientação | Em código | O resumo matinal tem temas, frequência e versão curta; as respostas da IA têm quatro tons. |
| 044 · Acompanhar conselho | Em código | A dica escolhida (digitada ou trazida da resposta da IA) recebe um dia de revisão; a pergunta aparece em Hoje e a resposta fica salva. |
| 045 · Orientação verificável | Parcial | Cada mudança de padrão e cada comparação de fator abre a lista de dias ou noites usados, com o valor de cada um. As respostas livres da IA não são ligadas automaticamente às amostras. |
| 046 · Cofre de APIs | Em código | É possível guardar ou remover a chave de cada provedor no armazenamento protegido pelo Android Keystore. |
| 047 · Provedor por tarefa | Em código | O app guarda provedor e modelo da pergunta sobre o sono e da segunda opinião, sem guardar chaves junto. |
| 048 · Estimativa de custo | Em código | O custo aproximado aparece antes do envio, conforme o modelo e o tamanho do texto, quando há tabela para o modelo. |
| 049 · Prévia editável | Em código | Antes de enviar é possível ocultar datas, origem e categorias (frequência, VFC, oxigênio, nota e estágios) e editar o texto final. |
| 050 · Codex e Antigravity | Em código | O app compartilha um Markdown com o relatório estruturado escolhido pelo usuário. |
| 051 · Leitura com escopo temporário | Em código | Uma chave por app, com dados escolhidos, prazo, cancelamento e registro de cada leitura. O provedor só fica ligado enquanto existe chave válida. Falta ler com um app real (por exemplo, Tasker) no celular. |
| 052 · Pesquisa geral no Perplexity | Em código | Somente a pergunta digitada segue para a pesquisa, com referências na resposta. |
| 053 · Comparação de respostas | Em código | Interruptor opcional na folha de IA envia a mesma pergunta e a mesma prévia revisada a dois provedores, com autorização por provedor e referência SHA-256 dos dados. A comparação local por palavras em comum (`AssistantAnswerComparison`) não verifica fatos. Falta validar com chaves reais. |
| 054 · Registro local de envios | Em código | O registro local guarda horário, provedor e modelo dos envios autorizados. Pode ser apagado pelo usuário. |
| 055 · Treinos sugeridos | Em código | O app procura nas leituras dos últimos 14 dias trechos com ritmo de caminhada ou corrida, ou batimentos altos sem passos, e mostra o motivo. Só entra na lista depois da confirmação, com o esporte escolhido, e pode ser removido. Os limites (100 e 140 passos por minuto, 64 % da máxima) são regras práticas do app. Falta conferir com dias reais. |
| 056 · Zonas por esporte | Em código | É possível definir as zonas por esporte ou para todos (pela máxima, pela reserva ou à mão). Cada alteração vira uma versão, e o treino continua lido com a que valia na data dele. Sem zonas próprias, seguem as da pulseira. |
| 057 · Voltas e parciais | Em código | Cada parcial traz ritmo ou velocidade, frequência cardíaca, cadência e subida entre o próprio início e fim. Parcial com leituras em menos da metade do tempo fica sem o valor. |
| 058 · Mesmo percurso | Em código | O detalhe do treino lista outros no mesmo percurso, em qualquer sentido, e mostra dois lado a lado. Também há a comparação com o treino anterior parecido. |
| 059 · Carga progressiva | Em código | O calendário de treino soma minutos planejados e registrados por semana, compara com a média das quatro semanas anteriores e mostra dias sem treino ao lado das metas escolhidas pelo usuário. |
| 060 · Calendário de treino | Em código | Sessões com dia, horário opcional, esporte, duração, distância, anotação e repetição semanal. Um treino do mesmo esporte no mesmo dia é vinculado sozinho; o usuário pode escolher outro, marcar como feito ou pulado. |
| 061 · Privacidade da rota | Em código | O corte das pontas e as zonas salvas pelo usuário valem ao compartilhar pelo detalhe e, desde este bloco, também pela lista de treinos. |
| 062 · FIT, TCX e GPX | Em código | Antes de compartilhar, o app mostra o percurso já filtrado, a contagem de pontos e os campos que estarão ou não no GPX, TCX ou FIT. |
| 063 · Registro de força | Em código | Exercícios, séries, repetições, carga e descanso, gravados a cada série. O nome do exercício é oferecido enquanto se digita, e a série já vem com as repetições e a carga da última vez. Séries de aquecimento são separadas das que contam, e uma série anotada pode ser corrigida. Série sem batimentos mostra "sem leitura"; carga vazia é peso do corpo, e não zero. |
| 064 · Matriz da Conexão Saúde | Em código | O painel informa autorização por leitura e escrita e contagens por tipo no envio mais recente. Os estágios exportados são limitados à sessão e não se sobrepõem; a regra tem teste sintético. |
| 065 · Incremental por tipo | Em código | A fila incremental preserva os identificadores e permite reenviar uma categoria. Mudanças durante um envio agendam uma tentativa seguinte; o APK compilou, mas a alteração ainda precisa de teste no Android. |
| 066 · Medições externas | Em código | Peso e pressão arterial autorizados aparecem com origem e data. A balança HBF-222T e o medidor HEM-6232T da Omron também são lidos direto por Bluetooth, com página própria. Falta provar com os aparelhos. |
| 067 · Duplicação entre apps | Em código | O reenvio usa IDs estáveis. A opção Não repetir treinos, desligada por padrão, deixa de enviar um treino que outro app já gravou e retira o que tiver sido enviado antes. Falta validar no aparelho. |
| 068 · Cópia cifrada no Drive | Externo | O app implementa o backup. Falta OAuth cadastrado e teste completo no aparelho. |
| 069 · Restauração verificável | Em código | A validação confere os arquivos e o banco antes de aplicar a cópia. A troca guarda originais para recuperar uma interrupção. |
| 070 · Migração direta entre celulares | Em código | Transferência pelo Wi-Fi local com código de uso único, arquivo criptografado e confirmação no aparelho que recebe. Falta validar com dois celulares, inclusive a permissão de rede local do Android 17. |
| 071 · Importação de concorrentes | Em código | Além do Mi Fitness, importa treinos de arquivos GPX, TCX e FIT, também compactados com gzip. Mostra o que há em cada arquivo antes de salvar e não importa o que divide horário com um treino já registrado. |
| 072 · Preferências portáveis | Em código | Além do backup completo, há exportação e restauração só dos ajustes, com verificação de integridade e sem tocar no banco. Falta testar a restauração no aparelho. |
| 073 · Tela Hoje configurável | Em código | É possível ordenar, exibir ou ocultar os cartões principais de sono, coração, SpO₂, estresse e atividade; as preferências entram no backup. A normalização e a movimentação têm testes sintéticos. No emulador Android 15, a tela em português foi revisada e uma alteração de visibilidade e ordem persistiu após reiniciar o app; falta revisão com dados reais no aparelho. |
| 074 · Prioridade do estado | Em código | A tela Hoje resume a conexão. O painel expande horários, progresso e a fila da Conexão Saúde. |
| 075 · Tendências navegáveis | Em código | Tendências por semana, mês e trimestre (13 semanas, uma barra por semana). |
| 076 · Recursos em PT-BR | Em código | Os recursos cobrem PT-BR, incluindo nomes dos esportes. A linguagem e o layout precisam de revisão em aparelho para todas as telas. |
| 077 · Gráficos acessíveis | Em código | As tendências, os detalhes por dia, semana e mês e os estágios do sono têm versão em texto, lida linha a linha. Falta a validação com TalkBack no aparelho. |
| 078 · Contraste e movimento | Em código | Alto contraste (7:1, com teste automático) e menos movimento são ajustes independentes; o contraste do Android 14 ou posterior também é respeitado. Falta conferir no aparelho. |
| 079 · Detalhe explicável | Em código | Todas as telas de detalhe mostram a cobertura usada nas médias; sono e sinais vitais mostram também a origem. |
| 080 · Widgets | Em código | Widgets opcionais de bateria e de último sono. O sono começa oculto, só aparece se o usuário ligar em Ajustes, some com o bloqueio do app ligado e pede para não ser oferecido na tela de bloqueio (Android 16 ou mais novo). Falta conferir na One UI. |
| 081 · Resumo por notificação | Em código | O boletim matinal é optativo, usa dados locais e oculta as medições na tela bloqueada. |
| 082 · Histórico de permissões | Em código | O app registra as mudanças percebidas ao abrir e oferece atalhos para revogar. |
| 083 · Retenção ajustável | Em código | Prazos separados para diagnóstico, consultas à IA, cópias exportadas e arquivos brutos de minutos, todos desligados por padrão. Nada importado, pendente de exportação ou necessário para cálculos é apagado. |
| 084 · Uso offline | Em código | A coleta, o histórico e as referências locais não usam a rede; um teste limita os arquivos que podem abrir conexão. Falta usar o app por um dia em modo avião com Bluetooth. |
| 085 · Bloqueio de informações | Em código | Bloqueio opcional com `BiometricPrompt` (biometria ou credencial Android) ao abrir o app, após 30 s em segundo plano e antes de exportações, envios à IA e backup local. Falta validar biometria e credencial em aparelho. |
| 086 · Compartilhamento com prazo | Em código | Coberto pelas chaves temporárias da ideia 051: prazo de 1 a 90 dias, limite do histórico e cancelamento imediato. |
| 087 · Diagnóstico revisável | Em código | O relatório mostra cada parte antes do envio e permite escolher quais entram. |
| 088 · Apagamento seletivo | Em código | Sono e treinos por período, incluindo arquivos brutos e fila da Conexão Saúde; cópias já enviadas exigem remoção no destino. |
| 089 · Conta Google opcional | Externo | O app contempla vincular, trocar e desvincular. Falta validar com o OAuth registrado. |
| 090 · Política no fluxo | Em código | Há avisos de Drive, IA, automações, Conexão Saúde, outro celular e chaves de leitura no momento da autorização. Falta alguém ler os textos e dizer se entendeu. |
| 091 · Recursos por variante | Em código | O mesmo registro separa modelos e versões e lista o que nunca é perguntado na M2459 com firmware 3.2.7. A comparação cresce quando outra variante se conecta. |
| 092 · Perfis de sensores | Em código | Sono, Treino e Autonomia mostram cada mudança antes do envio e só tocam nos campos que a pulseira informou. Os valores anteriores ficam salvos e podem voltar. Falta confirmar na Band. |
| 093 · Saúde da pulseira | Em código | A página reúne modelo, firmware, bateria, última sincronização, desconexões e consumo medido em % por dia, também por perfil. A pulseira não informa desgaste da bateria. |
| 094 · Miniapps compatíveis | Em código | Instalação e remoção de pacotes compatíveis existem. Falta validar tamanhos, versões e falhas em outras variantes. |
| 095 · Mostrador noturno | Externo | O app já monta e instala um mostrador próprio, com as fotos da pessoa e um desenho à parte para a tela sempre ativa (`spec-face-rpk-formats.md` §1.10). Falta fazer o noturno e medir brilho, alarmes e consumo na Band. |
| 096 · Formatos sintéticos | Em código | Os testes do protocolo usam amostras fictícias de sono, atividade, treino e transporte. |
| 097 · Comparação de firmware | Externo | Registrar cobertura e consumo de versões oficiais usando a mesma variante. |
| 098 · Firmware autorizado | Externo | Identificar revisão da placa, ambiente autorizado e recuperação demonstrada em bancada. |
| 099 · Atualizações compatíveis | Externo | Validar instalação e recuperação autorizadas antes de oferecer gravação ao celular. |
| 100 · Etiquetas de hábitos | Em código | O diário de sono permite escolher etiquetas de hábitos e cadastrar etiquetas próprias para as noites. |
| 101 · Lembretes por contexto | Em código | A tentativa de coleta ao despertar e o resumo matinal têm seleções independentes de dias. A janela que cruza a meia-noite tem teste sintético. Falta validar os agendamentos no aparelho. |
| 102 · Ciclo opcional | Em código | Há rastreador local, controles compatíveis e importação autorizada de menstruações já encerradas da Conexão Saúde, sem alterar as registradas no app. Falta validar o envio na variante da Band. |
| 103 · Diário de sintomas | Em código | Diário com intensidade, horário, duração e nota; compara medianas de sono, repouso e treino em dias com e sem o sintoma, com mínimo de 3 e 7 dias. |
| 104 · Metas sustentáveis | Em código | Pausas por período; os dias em pausa saem do numerador e do denominador das metas em Tendências. |
| 105 · Respiração guiada | Em código | Três ritmos, avaliação antes e depois e frequência ao vivo quando a pulseira envia. |
| 106 · Padrões mensais | Em código | Um painel no mês e no trimestre reúne as mudanças de rotina maiores que a variação dos próprios dias, a diferença entre folgas e dias de trabalho e quanto foi registrado. |
| 107 · Relatório para consulta ou treino | Em código | O relatório aceita 7 ou 30 dias, com seções de sono, treinos, leituras e diário, campos à escolha e revisão antes de compartilhar. |
| 108 · Experiência comparada | Externo | Medir as mesmas tarefas na Band e nos apps concorrentes usando o roteiro documentado. |
