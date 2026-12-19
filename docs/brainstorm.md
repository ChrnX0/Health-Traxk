# 108 ideias para o Health-Traxk

O ponto de partida é a Xiaomi Smart Band 10 com firmware original. As ideias abaixo incluem recursos propostos e melhorias sobre recursos existentes. A disponibilidade de uma métrica depende do modelo, firmware e modo de monitoramento. Sessões, estágios e pontuações podem conter estimativas. O app deve mostrar quais medições sustentam cada interpretação.

[Acompanhar a implementação das 108 ideias](execucao-brainstorm.md)

## Sincronização, Bluetooth e bateria

001. **Fila visível de sincronização.** Mostrar separadamente downloads da Band, registros salvos e envios pendentes à Conexão Saúde.
002. **Retomada por arquivo.** Continuar do primeiro arquivo pendente depois que a conexão Bluetooth cair durante uma transferência.
003. **Reconciliação periódica.** Conferir as últimas noites da Band e do banco local para recuperar registros que chegam atrasados.
004. **Diagnóstico da reconexão.** Traduzir falhas de permissão, descoberta, conexão e autenticação em passos distintos.
005. **Sincronização ao despertar.** Oferecer uma tentativa adicional perto do horário habitual de acordar para antecipar o resumo do sono.
006. **Envio adaptado à bateria.** Permitir reduzir transferências de histórico em bateria baixa e priorizar o sono e as métricas mais recentes.
007. **Perfil de autonomia.** Comparar a duração de ciclos de carga com frequências diferentes de amostragem e indicar o ganho observado.
008. **Histórico de conexão.** Exibir horários e duração das quedas para ajudar a identificar padrões com distância, tela bloqueada ou treinos.
009. **Teste automatizado de recuperação.** Simular no fluxo de desenvolvimento reinício, revogação de permissão e registros repetidos antes de publicar um APK.

## Dados, cobertura e procedência

010. **Origem por valor.** Identificar no detalhe a Band, a Conexão Saúde, um arquivo importado ou um registro manual.
011. **Cobertura diária por métrica.** Mostrar no gráfico em que horas houve amostras e em que horas houve lacunas.
012. **Mapa de recursos por firmware.** Mostrar quais medições foram observadas na versão instalada da Band e quais continuam sem validação.
013. **Indicadores de qualidade.** Assinalar leituras isoladas ou períodos muito esparsos sem alterar o valor recebido.
014. **Correções reversíveis.** Permitir ocultar uma sessão ou corrigir sua classificação, preservando o dado recebido no histórico.
015. **Linha do tempo com fusos.** Interpretar sessões de viagens com o horário de origem e permitir alternar para o horário local atual.
016. **Inspeção de uma amostra.** Mostrar no detalhe o horário, unidade, intervalo da amostragem e origem do número exibido.
017. **Comparação de fontes.** Colocar lado a lado a Band e outro dispositivo escolhido, incluindo intervalos em que só um registrou dados.
018. **Auditoria de importação.** Apresentar contagens de registros válidos, duplicados, incompatíveis e pendentes antes de incorporar o histórico.

## Sono e cochilos

019. **Linha do tempo da noite.** Alinhar estágios, despertares, frequência cardíaca, SpO₂ e VFC onde a Band entregar amostras.
020. **Confiança por noite.** Informar quanto da noite teve cobertura e separar estágios estimados pela Band de anotações manuais.
021. **Cochilos em contexto.** Exibir cochilos separados da noite principal e refletir ambos no total de sono em 24 horas.
022. **Ajuste manual de limites.** Corrigir horários de início e fim quando a pulseira confundir tempo deitado com sono.
023. **Diário em dez segundos.** Registrar pela manhã qualidade percebida, energia e fatores escolhidos pelo usuário.
024. **Regularidade semanal.** Comparar horários de dormir, acordar e ponto médio do sono entre dias úteis e fins de semana.
025. **Rotina de desaceleração.** Programar lembrete discreto antes de dormir e acompanhar mudanças no horário em que o sono costuma começar.
026. **Relatório de interrupções.** Diferenciar despertares estimados, remoção da pulseira e ausência de amostras na linha do tempo.
027. **Comparação de períodos.** Ver se a duração, a regularidade e o descanso percebido mudaram entre quatro semanas escolhidas.

## Coração, oxigenação e recuperação

028. **Referência cardíaca pessoal.** Mostrar mediana, faixa habitual e quantidade de dias válidos para a frequência em repouso.
029. **VFC em contexto.** Comparar RMSSD entre noites com amostragem suficiente e indicar a unidade e a duração da janela.
030. **Histograma de oxigenação.** Mostrar a distribuição das amostras noturnas da Band e a fração da noite coberta.
031. **Frequência noturna por estágio.** Permitir comparar medianas por estágio onde as duas séries se sobrepõem.
032. **Recuperação após treino.** Visualizar a queda da frequência cardíaca no primeiro e no segundo minuto quando houver dados.
033. **Medição guiada em repouso.** Oferecer uma sessão curta com cronômetro e registrar postura, horário e consistência das leituras.
034. **Controle de alertas pessoais.** Permitir ajustar regras de observação com confirmação por leituras repetidas e horário silencioso.
035. **Recuperação multifatorial.** Mostrar separadamente a contribuição de sono, repouso, VFC e carga, com opção de omitir métricas.
036. **Relatório para consulta.** Exportar tendências, lacunas, contexto e amostras escolhidas em um PDF de leitura simples.

## IA local e orientação

037. **Resumo matinal local.** Gerar três observações com base na última noite e nas referências pessoais disponíveis.
038. **Perguntas respondidas pelo histórico.** Consultar por linguagem natural comparações como sono em dias com e sem caminhada, executadas sobre dados locais.
039. **Experimento pessoal de rotina.** Acompanhar uma mudança por vez, como horário do café, com período de referência e critérios definidos.
040. **Força da evidência.** Exibir tamanho da amostra, variabilidade e fatores que podem explicar uma associação.
041. **Correção de contexto.** Permitir marcar viagem, doença, mudança de turno e noites atípicas para ajustar a comparação.
042. **Memória revisável.** Mostrar o que o app aprendeu sobre horários e preferências, com controles para corrigir ou apagar.
043. **Preferências de orientação.** Ajustar frequência, tom e temas de recomendações com feedback de utilidade.
044. **Acompanhamento de uma dica.** Retomar depois de alguns dias e perguntar se a mudança foi praticável ou fez diferença.
045. **Explicação verificável.** Vincular cada afirmação numérica do assistente às noites, treinos ou amostras que a sustentam.

## Assistentes externos e APIs

046. **Cofre local opcional.** Guardar chaves próprias de Claude, Gemini, Grok ou Perplexity com proteção do Android Keystore e opção de remoção.
047. **Preferências por tarefa.** Escolher um provedor para resumos, outro para perguntas e processamento local para registros sensíveis.
048. **Estimativa de custo.** Mostrar o modelo selecionado e o custo aproximado de uma consulta antes de iniciar, quando houver tabela disponível.
049. **Prévia editável de compartilhamento.** Retirar datas, rotas e anotações dos dados que seriam enviados ao provedor.
050. **Exportação para Codex e Antigravity.** Preparar um arquivo estruturado de dados autorizados e um contexto que possa ser importado de forma manual.
051. **Integração autorizada de leitura.** Avaliar uma API com escopos e expiração para clientes compatíveis, exibindo quando e por quem os dados foram consultados.
052. **Consulta bibliográfica com Perplexity.** Solicitar fontes sobre uma pergunta geral usando texto sem identificadores por padrão.
053. **Comparação de respostas.** Para quem optar por enviar a mesma pergunta a dois provedores, destacar pontos de concordância e incerteza.
054. **Registro local de envios.** Mostrar data, provedor, modelo e categorias compartilhadas para auditoria e exclusão do histórico local.

## Atividade, treinos e condicionamento

055. **Fila de treinos sugeridos.** Detectar sessões prováveis na atividade diária e pedir confirmação antes de adicioná-las.
056. **Zonas cardíacas por esporte.** Permitir faixas com origem documentada e preservar as zonas utilizadas nos relatórios anteriores.
057. **Voltas e parciais.** Alinhar ritmo, cadência, frequência cardíaca e altimetria para treinos com amostras.
058. **Comparação no mesmo percurso.** Colocar dois treinos autorizados lado a lado com distância, ritmo e esforço observado.
059. **Planejador de carga progressiva.** Mostrar volume recente e dias de recuperação em relação às metas escolhidas.
060. **Calendário de treino.** Programar sessões, marcar concluídas e comparar o planejado com o registrado.
061. **Privacidade da rota por zona.** Ocultar trechos próximos a locais escolhidos antes de compartilhar um mapa.
062. **Exportação de treino interoperável.** Oferecer FIT, TCX ou GPX conforme os campos disponíveis e prévia da rota incluída.
063. **Sessões de força.** Registrar séries, carga e descanso no celular, incorporando a frequência cardíaca quando disponível.

## Integrações, backup e migração

064. **Matriz da Conexão Saúde no app.** Mostrar permissões de leitura e escrita e o último resultado de cada tipo.
065. **Carga incremental por tipo.** Transferir apenas janelas alteradas e permitir recuperar o histórico de um único tipo.
066. **Importação seletiva de medições externas.** Oferecer leitura opcional de peso, pressão ou outras categorias com a origem preservada.
067. **Deduplicação entre apps.** Usar intervalos e origem para evitar somar etapas ou exercícios provenientes da mesma sessão.
068. **Cópia automática cifrada no Drive.** Avaliar OAuth com acesso aos arquivos criados pelo app, versão recuperável e consentimento explícito.
069. **Restauração verificável.** Conferir integridade e versão do backup antes de modificar o banco no novo aparelho.
070. **Migração direta entre celulares.** Transferir o histórico por uma sessão temporária autorizada nos dois aparelhos.
071. **Importadores de concorrentes.** Aceitar formatos de exportação documentados dos serviços mais usados e apresentar um relatório de correspondência.
072. **Portabilidade de preferências.** Exportar separadamente metas, visualização, alertas e regras para reutilizar sem copiar medições.

## Interface, acessibilidade e uso diário

073. **Tela Hoje personalizável.** Reordenar cartões, escolher as métricas do resumo e ocultar itens que não foram ativados.
074. **Hierarquia de status.** Exibir a última sincronização por padrão e expandir detalhes quando houver uma ação pendente.
075. **Painel de tendências navegável.** Alternar entre semana, mês e trimestre preservando a métrica e o intervalo selecionados.
076. **Textos em PT-BR revisados.** Uniformizar as telas principais e secundárias com termos usados no Android e na Conexão Saúde.
077. **Gráficos acessíveis.** Fornecer resumo para TalkBack, tabela alternativa e navegação entre pontos com foco.
078. **Tema com contraste e movimento configuráveis.** Suportar fontes maiores, contraste elevado e animações reduzidas.
079. **Detalhe explicável.** Mostrar unidade, período, fonte e motivo para dados ausentes no próprio cartão.
080. **Widgets de bateria e sono.** Oferecer opções com controles de privacidade para ocultar valores quando o celular estiver bloqueado.
081. **Resumo por notificação.** Entregar um boletim opcional depois de uma noite sincronizada ou quando existir uma ação necessária.

## Privacidade e controle

082. **Histórico de permissões.** Informar quando Bluetooth, localização, Conexão Saúde ou IA externa foram habilitados e como revogar o acesso.
083. **Retenção ajustável.** Definir prazos separados para backups, diagnósticos, arquivos brutos e conversas.
084. **Modo offline completo.** Consolidar monitoramento, histórico e orientação local para uso com acesso à internet desativado.
085. **Bloqueio da área sensível.** Exigir biometria ou credencial do Android ao abrir ou exportar medições.
086. **Compartilhamento com prazo.** Para integrações futuras, revogar o acesso aos relatórios e apresentar quem já os consultou.
087. **Diagnóstico com prévia.** Permitir ver e remover horários, identificadores e dados antes de exportar registros técnicos.
088. **Apagamento granular.** Excluir um intervalo ou categoria e deixar claro quais cópias exigem remoção no sistema ou serviço de destino.
089. **Conta Google opcional para backup.** Permitir vincular, trocar e desconectar a conta do Drive com o histórico local disponível.
090. **Política de dados no próprio fluxo.** Mostrar no ponto da decisão que dados saem do dispositivo, para onde vão e para qual finalidade.

## Pulseira e firmware

091. **Painel de recursos por variante.** Diferenciar modelos e disponibilizar apenas comandos e recursos validados naquela variante.
092. **Perfis de sensores.** Alternar entre configurações de sono, treino e autonomia que a Band comprovadamente suporta.
093. **Saúde do dispositivo.** Mostrar versão do firmware, bateria e diagnóstico de sincronização em uma única tela.
094. **Instalação de miniapps compatíveis.** Organizar catálogo, tamanho, versões e remoção usando os mecanismos suportados pela Band.
095. **Mostrador para rotina noturna.** Exibir alarmes e horário de dormir com baixo brilho e interação mínima.
096. **Laboratório de formatos com dados sintéticos.** Validar parsers com arquivos fictícios e identificar lacunas de interpretação.
097. **Registro de comportamento por versão.** Medir mudanças de cobertura e consumo em atualizações oficiais da Band.
098. **Prova de conceito de firmware autorizado.** Investigar ambiente e hardware de desenvolvimento que aceitem firmware próprio por um mecanismo documentado.
099. **Validação de atualizações compatíveis.** Antes de oferecer instalação, verificar variante, versão, procedência, carga e caminho documentado de recuperação.

## Rotinas, contexto e acompanhamento

100. **Etiquetas de hábitos personalizadas.** Registrar fatores como cafeína, horários de treino, deslocamentos ou trabalho em turno.
101. **Lembretes adaptados ao contexto.** Ajustar horários com base em preferências, dias úteis e programações autorizadas.
102. **Acompanhamento de ciclo opcional.** Integrar registros manuais ou dados autorizados e permitir manter essa área privada.
103. **Diário de sintomas.** Registrar intensidade e duração e visualizar lado a lado com sono, treino e frequência em repouso.
104. **Indicador de metas sustentáveis.** Acompanhar médias e consistência ao longo de semanas, com pausas previstas para recuperação.
105. **Rotinas de respiração.** Oferecer sessões guiadas e mostrar como o usuário avaliou o efeito depois de cada prática.
106. **Resumo de padrões por mês.** Destacar o que mudou na rotina, quais medições acompanharam e quais períodos ficaram sem cobertura.
107. **Relatório para treinador ou profissional de saúde.** Escolher o período e as seções, revisar o documento e compartilhar manualmente.
108. **Comparativo de experiência com concorrentes.** Medir em tarefas equivalentes o tempo para reconectar, encontrar uma noite, exportar dados e configurar permissões.

## Ordem sugerida

1. **Confiar nos dados.** Priorizar 001, 002, 009, 010 e 011. Verificar se uma segunda tentativa recupera amostras sem duplicá-las e se é fácil identificar a origem de cada valor.
2. **Entender o sono.** Priorizar 019, 020, 022, 023 e 027. Testar com noites completas, cochilos e sessões interrompidas para verificar se a interface representa as diferenças.
3. **Orientar com evidência.** Priorizar 037, 039, 040 e 045. Medir se o usuário consegue abrir as observações que sustentam uma dica e reconhecer quando faltam noites para comparar.
4. **Portar e integrar.** Priorizar 064, 068, 069 e 089. Testar restauração em outro aparelho e manter configurações e integrações externas opcionais.
5. **Validar novos recursos da pulseira.** Começar por 091, 096 e 097. A viabilidade de firmware próprio depende de um caminho documentado e autorizado para a variante.
