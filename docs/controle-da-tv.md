# TV pelo pulso

O miniapp **TV** transforma a Band 10 em controle remoto de uma TV com Google TV ou Android TV. O toque vai da pulseira ao celular por Bluetooth e do celular à TV pelo Wi-Fi da casa. Nada passa pela internet.

## O que foi pesado

A pulseira já traz um controle remoto próprio, escondido num esporte (812), e um fluxo de movimento bruto (esportes 810 e 812). A leitura do programa 3.2.7 e o que donos de outras Band 10 já mediram estão em [spec-wrist-remote-motion.md](protocol/spec-wrist-remote-motion.md).

| Caminho | O que dá | Por que sim ou não |
| --- | --- | --- |
| Controle do esporte 812 (8/83 e 8/84) | Seis teclas sem nome, na terceira página de um treino | **Não.** Precisa de um treino aberto, que soma calorias que ninguém gastou, liga o sensor de batimento e acaba quando a conexão cai. A tecla não diz o que faz nem se funcionou |
| Movimento bruto (8/53) | Acelerômetro e giroscópio a 100 Hz | **Não por ali.** Pelo mesmo treino fantasma. Um miniapp lê o acelerômetro sem treino nenhum, e é por ele que o movimento entra no app |
| Comandar a tela do próprio celular | Rolar, passar página | **Não.** No Android isso pede um serviço de acessibilidade, e bancos brasileiros desconectam a conta de quem tem um ligado |
| Comandar a TV por um miniapp | Teclas com desenho, estado e volume na tela do pulso | **Sim.** O celular já fala com o miniapp, e a TV já tem um controle oficial pela rede |

## Como funciona

1. **Parear, uma vez.** No app, em TV pelo pulso, a pessoa escolhe a TV achada na rede e digita o código que aparece nela. O código prova que é aquela TV: ele depende dos certificados dos dois lados. O app guarda a impressão digital da chave da TV e recusa quem mostrar outra.
2. **Usar.** A pulseira abre o miniapp e manda `hello`. O celular conecta à TV e devolve nome, estado e volume. Cada toque vira uma tecla, e a resposta diz se a TV recebeu.
3. **Escolher.** Com mais de uma TV pareada, a pulseira mostra o nome da que está em uso. Tocar no nome abre a lista; um toque sem querer nunca troca de TV.
4. **Parar.** A conexão com a TV só existe enquanto alguém usa: ela fecha sozinha um minuto depois do último toque.

O protocolo da TV está em [spec-android-tv-remote.md](protocol/spec-android-tv-remote.md). O código puro fica em `protocol/tv`, o lado do celular em `app/tv` e o miniapp em `bandapp/tv`.

## Regras

- **Um toque nunca é repetido às cegas.** Se a TV não confirma que está ouvindo, o pulso vibra longo e diz por quê. Uma tecla atrasada mais de 4 segundos é jogada fora: ninguém quer que a TV desligue sozinha depois.
- **Tecla presa não existe.** Segurar uma seta repete enquanto a pulseira confirma que o dedo continua lá. Sem confirmação por 1,2 s, para.
- **TV em espera só mostra Ligar.** Uma TV Android em espera engole as outras teclas.
- **Ligar nunca desliga.** A tecla da TV é uma só para ligar e desligar. A pulseira diz como mostrava a TV na hora do toque, e o celular não manda nada se ela já mudou.
- **Duas TVs de mesmo nome** viram “Chromecast” e “Chromecast 2”, porque no pulso uma TV é só o nome dela.
- **O segredo não sai do celular.** A chave que a TV aceita fica selada pelo cofre do Android e fora de toda cópia de segurança. Celular novo pareia de novo.
- **Nada do que passa na TV é lido.** A TV conta qual app está aberto; o app ignora e não guarda.

## O que fica para depois

- Computador, por Bluetooth, com as mesmas teclas.
- TVs sem Google TV (webOS, Tizen, Roku), cada uma com o seu protocolo.
