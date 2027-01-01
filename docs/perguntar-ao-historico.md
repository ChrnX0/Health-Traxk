# Perguntar ao seu histórico

A pessoa escreve "quantas noites dormi menos de 6 horas em novembro?" ou "durmo pior quando bebo?" e o app responde com os números dela. A resposta é feita no telefone, sem internet, sem chave e sem inteligência artificial: o app lê a pergunta por regras e quem faz a conta é o mesmo código das outras telas.

Este arquivo diz o que as perguntas podem dizer, o que foi decidido onde a língua deixa dúvida, e quanto o leitor acerta.

## Explicar com IA

Desligado de fábrica. Ligado, cada resposta ganha o botão "Explicar com o Claude". Antes de sair, a página mostra o texto exato que vai para a Anthropic: a pergunta e o que o app respondeu, sem mais nada. Numa média ou num total vão também os valores de cada dia ou noite, os mesmos do gráfico. Sem nenhum número na resposta, o botão não aparece. As datas vão como "há N dias", a menos que se ligue "Enviar também as datas" naquele envio; a pergunta vai como foi escrita. A chave é de quem usa. A IA é instruída a não calcular nem diagnosticar, e o que ela diz aparece com o nome dela, separado das respostas do app.

Sem internet (ou quando o Claude não responde), o botão é "Explicar no celular": o Gemini Nano escreve, sem nada sair, a partir do mesmo texto, com menos linhas (cerca de 4000 tokens é o que ele lê). O modelo é do Android; onde ainda não está no celular, a página oferece baixá-lo enquanto há internet.

## Regras

1. **Nenhum número sai de um modelo.** A resposta é uma conta sobre o que está guardado, a mesma que as outras telas fazem (`docs/motor-de-descobertas.md`, `HealthNumbers`, `PersonalRange`, `TwoGroups`).
2. **O que foi entendido aparece sempre**, junto com as datas e com quantos dias têm o número. Quem lê vê na hora se a pergunta foi mal entendida, e troca o número ou o período num toque.
3. **Palavra que o app não entendeu não some.** Todo termo que carrega sentido tem que ser usado por uma regra. Se sobrar algum, a resposta diz qual foi e que não contou com ele.
4. **Dado que falta fica faltando.** Um período sem medida responde que não há medida.
5. **Nada de diagnóstico nem de remédio.** "Estou com apneia?" recebe o que o app pode mostrar, nunca um sim ou um não. "O que devo fazer?" recebe o que os dados pedem atenção agora, pelas regras dos recados do dia; a quem pergunta de remédio, dose ou médico, o app diz que não tem como saber e mostra o mesmo, sem nunca dizer que está tudo bem.

## O que foi decidido onde a língua deixa dúvida

- **A noite tem o nome do dia em que terminou**, como no resto do app, mas quem pergunta fala de outro jeito. Para o sono, "hoje", "ontem", "essa noite" e "noite passada" são a mesma noite, a que terminou hoje; "sábado" e "dia 10" são a noite que começou naquela data. A resposta escreve sempre "noite de 12 para 13 dez.", para não ficar dúvida.
- O que é medido dormindo mas pertence ao dia (VFC, frequência de repouso, oxigênio, respiração) segue a data da tela Hoje: "ontem" é ontem.
- **"Semana passada" é a semana do calendário; "últimos 7 dias" e "última semana" são os 7 dias até hoje.** O mesmo vale para mês e ano.
- Verbo no presente fala do costume ("quanto durmo", "ando mais no fim de semana": as últimas 4 semanas, ou todos os fins de semana). No passado fala do que houve ("quanto dormi": a última noite; "no fim de semana": o último).
- "Mais" e "menos" valem pela quantidade, "melhor" e "pior" pelo que é bom naquele número: a melhor noite vai pela pontuação do sono, e o melhor repouso é o mais baixo. Peso e pressão não têm lado bom.
- "Alto", "baixo", "bem" e "mal" querem dizer acima ou abaixo do normal da própria pessoa, ou do limite publicado quando o número tem um.

## Como foi medido

As perguntas de prova (`protocol/src/test/resources/ask/`), cada uma com o que ela quer dizer, foram escritas antes do leitor de perguntas. Elas dizem o que ele tem que saber; não provam nada sobre perguntas que ele nunca viu.

Para isso há uma prova separada, com perguntas escritas por outros e lidas só depois de o leitor estar pronto. Os limites foram escritos antes:

- **errada sem aviso** (responde outra coisa e não diz que faltou entender algo): no máximo 2 em cada 100;
- **entendida por inteiro**: pelo menos 80 em cada 100 das que falam de algo que o app tem.

## Resultado da prova (29/12/2026)

100 perguntas (60 em português, 40 em inglês) escritas por outro modelo, que só recebeu a lista do que o app guarda e nunca viu o leitor. A primeira leitura, antes de qualquer conserto:

- **errada sem aviso:** 2 em 100 ("swimming sessions 2026" lido como 2026 metros ou mais; "cochilos da semana, quanto tempo" respondido em dias);
- **entendida por inteiro:** cerca de 86 em 100 das que falam de algo que o app tem. Nas outras a página diz que palavra ou pergunta ficou de fora.

A correção foi feita por quem escreveu o leitor, não por um usuário, e as perguntas vêm de um modelo, não de gente: é um indício, não uma medida do uso real. Depois da prova foram consertados o ano lido como quantidade e "spo2" em português. A de "quanto tempo" nos cochilos continua.

## Conversa com o Claude

Com o Claude ligado e internet, a página Perguntar leva a uma conversa. O Claude tem uma ferramenta, `consultar_historico`: faz uma pergunta curta, o app responde pelo mesmo leitor e pelas mesmas contas da página (`protocol/ask`) e mostra o texto exato que voltaria; nada volta sem o toque em Enviar. No máximo 3 pedidos seguidos (depois ele tem de responder com o que tem) e US$ 0,50 por conversa, pelo preço do modelo e pelos tokens que a Anthropic informa; antes de enviar, o teto conta cada byte do pedido como um token, para nunca dizer menos do que será cobrado. A conversa não é gravada e o modelo não muda no meio dela. Código: `health/ClaudeChat.kt`, `ui/ask/AskChat.kt`.
