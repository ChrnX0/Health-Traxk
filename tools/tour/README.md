# Fotos das telas sem aparelho

`ScreenTour` abre a `MainActivity` de verdade no Robolectric, com um banco de dados inventado, e guarda uma foto de cada parada. Serve para comparar antes e depois; não substitui o teste no celular.

```bash
tools/tour/tour.sh tools/tour/screens.txt /tmp/tour            # 1ª vez: sem banco, grava um vazio em /tmp/tour
python3 tools/tour/seed.py /tmp/tour/health.db                 # 4 meses de dados inventados
python3 tools/tour/seed_extra.py /tmp/tour/health.db           # energia, luz, movimento e respiração, com pausas em duas noites
tools/tour/tour.sh tools/tour/screens.txt /tmp/tour /tmp/tour/health.db
```

Com `TOUR_ALONE=1` na frente do comando, a Conexão Saúde inventada não tem nada de outro app: é como o app fica para quem só tem a pulseira.

Cada linha do roteiro é `nome|qualificadores|passo>passo`. Qualificadores: `tall` (tela alta), `night`, `big` (letra 1,5×), `huge` (letra 2×, a maior do Android), `x1.15` (letra 1,15×, ou outro número), `english` (em inglês), `ampm` (relógio de 12 horas), `narrow` (384 dp de largura, como o S25+, em vez de 411), `zoomed` (320 dp, com o zoom de tela do celular no máximo), `half` (metade da tela do S25+, com outro app na outra; use com `narrow` ou `zoomed`), `lying` (S25+ deitado, com a câmera à esquerda e os três botões do sistema à direita), `typing` (S25+ em pé com o teclado aberto; nos dois, o que o celular põe por cima do app sai sombreado), `band` (com uma pulseira inventada conectada). Passos: `tab:TODAY|TRENDS|HEALTH|WORKOUTS|BAND`, `route:Sleep`, `route:HealthArea:SLEEP` (a página de uma área da Saúde), `route:Metric:STEPS`, `route:Workout:<início>`, `route:OtherApp:<tipo>`, `route:AppRules:<pacote>`, `scroll:<dp>`, `wait:<ms>`, `live` (a pulseira inventada conta 26 minutos de uma corrida; este e os seis seguintes pedem `band`), `lost` (o contato cai no meio dessa corrida), `wrist:<esporte>` (a pulseira inventada começa um treino), `over` (ela encerra esse treino, e o registro dele não chega), `page:<esporte>` (só a página desse esporte fica aberta nela, à espera do começo), `found` (o GPS acha o celular), `away` (ela sai do alcance), `later:<minutos>` (passa esse tempo), `cities:<nome>=<graus>;<nome>=<graus>` (liga o clima com essas cidades inventadas, a primeira como principal), `room:<n>` (a pulseira só guarda esse número de cidades), `faces:<id>=<nome>;<id>=<nome>` (os mostradores da pulseira, com o primeiro em uso: os de fábrica como eles são, com o nome que o app dá a eles e os que faltarem aqui escondidos, e qualquer outro id como um que veio de arquivo, com dois estilos), `camera` (a pulseira inventada passa a ter a Câmera na lista de apps), `button` (o celular aceitou o botão dessa Câmera), `pin:open` e `pin:locked` (a pulseira inventada tem um PIN, e está aberta ou bloqueada), `shot:<sufixo>`, `dump`, `type:<campo>=<texto>` (escreve num campo), `pick:<texto>` (mostra o próximo valor do gráfico que tem esse texto no cartão), ou um texto da tela para tocar.

O passo `nights` põe no celular cinco noites que a pulseira gravou para o estudo de apneia, também inventadas. O passo `lifts` anota três exercícios em cada treino de força do banco, e o `routine` põe três sessões de força em cada uma das últimas catorze semanas. O `stronger` põe duas por semana durante um ano, com exercícios que sobem, um que cai e um que fica igual. O `going` põe uma sessão de força em andamento e outra que acabou meia hora antes. O `hearts` põe o treino de força de ontem ao meio-dia, com o batimento de cada segundo, e a sessão das séries dele. O `unwritten` põe esse treino sem nenhuma série anotada, e uma sessão da semana anterior. O passo `felt` dá uma nota a cada treino do banco. O passo `diary` preenche o diário matinal de todas as noites do banco: depois de beber, o coração em repouso sobe 5 bpm, a VFC cai um quarto e a noite ganha um ponto a menos; café, tela, cochilo e uma etiqueta com as palavras da pessoa ("chá de camomila") não mudam nada. O passo `cpap` entra numa conta do myAir que ninguém tem, com um CPAP usado em quase todas as noites que o banco traz (`route:CpapNight:<n>` abre a que acabou há `n` dias); ele vale até o fim do roteiro, então as fotos de antes da entrada na conta vêm primeiro. O passo `omron` pareia com este celular uma balança e um medidor de pressão que ninguém tem, com dois meses de medidas (`route:Omron:SCALE` e `route:Omron:PRESSURE` abrem as páginas deles), e também vale até o fim do roteiro. O passo `week:3` põe em andamento uma semana de medidas da pressão que começou há três dias, com três medidas em cada manhã e em cada noite desde então; em `week:5:12`, que já acabou, faltam as doze últimas.

O passo `photos:<arquivo>;<arquivo>` começa um mostrador com as imagens desses arquivos do computador, como se tivessem sido escolhidas na galeria. A página é `route:PhotoFace`.

O passo `used` põe no celular o que uma pulseira inventada anotou do próprio uso: a tela de cada dia, a hora em que foi tirada e posta, as cargas e os desligamentos.

O passo `tvs` põe na rede do celular três TVs de mentira, com duas já pareadas: a "Sala de estar", que está em uso, e a "Quarto". A terceira, "Escritório", serve para parear. Com `tvs:off` a que está em uso está desligada, com `tvs:away` está fora da tomada, com `tvs:refuses` esqueceu este celular, e com `tvs:nowifi` o celular está fora do Wi-Fi. Com `tvs:none` não há nenhuma pareada. O passo `tvapp` põe o app TV na pulseira inventada.

O passo `moments` põe no celular 42 dias de uma vida inventada (`LivedDays.kt`): agenda, chamadas, mensagens, músicas, apps e lugares, cada um com o quanto mexe com o batimento, no lugar das noites e dos batimentos do banco nesses dias. Vale até o fim do roteiro, então o que se quer ver sem ele vem antes. As páginas são `route:HeartMovers`, `route:HeartMoversAll` e, para uma coisa só, `route:HeartMover:<tipo>:<chave>`, como `route:HeartMover:MEETING:diretoria`: os tipos são os de `LifeThing.Kind`, e a chave é o nome em minúsculas, o pacote do app ou o número do lugar.

O passo `history:5` deixa o envio de todo o histórico à Conexão Saúde pela metade, com cinco pedaços enviados; em `history:5!`, o seguinte foi recusado. Com `history:steps=5`, é só o dos passos (os nomes dos tipos estão em `METRIC_SPECS`).

## Notificação do treino

`NotificationOnAndroid17Test` desenha a notificação do treino com os layouts do próprio Android 17 (não os da One UI). Precisa do Java 21:

```bash
NOTIFICATION_PHOTOS=/tmp/fotos ./gradlew :app:testDebugUnitTest --tests '*NotificationOnAndroid17Test' --rerun
```
