# Privacidade do Health-Traxk

O Health-Traxk não tem servidor próprio, não tem anúncios e não envia os seus dados a quem o faz. Eles ficam no celular. Só saem dele nos casos abaixo, todos opcionais, fora a consulta de atualização.

## Google Drive

Se você ativar o backup, o app envia a cópia **já cifrada com a sua senha** para a pasta própria dele no seu Drive (escopo `drive.appdata`). Ele não vê os seus outros arquivos. Sem a senha, a cópia não abre.

O uso das informações recebidas das APIs do Google segue a [Política de dados do usuário dos serviços de API do Google](https://developers.google.com/terms/api-services-user-data-policy), inclusive os requisitos de uso limitado.

Para parar: desvincule a conta na tela do backup ou remova o acesso em [myaccount.google.com/permissions](https://myaccount.google.com/permissions). A cópia já enviada continua no Drive até você apagar os dados do app nas configurações do Google Drive.

## Outros serviços

- **Tempo e ar:** o [Open-Meteo](https://open-meteo.com) recebe as coordenadas do lugar consultado, ou o nome que você procurar.
- **Assistente com chave sua:** quando você pede, o texto vai ao provedor que você escolheu (Anthropic, OpenAI, Google, Perplexity ou xAI). Se você autorizar o resumo diário, o retrato do dia vai à Anthropic uma vez por dia sem outro toque; o app guarda no celular o que saiu, e desligar para os envios.
- **Gemini Nano:** sem internet, a explicação é escrita no próprio celular. A biblioteca ML Kit, do Google, que chama o modelo, envia ao Google dados do aparelho, do app, identificadores para diagnóstico e medidas de desempenho ([o que ela coleta](https://developers.google.com/ml-kit/android-data-disclosure)); o texto perguntado e a resposta não são enviados ([termos](https://developers.google.com/ml-kit/terms)).
- **myAir:** se você ligar a sua conta, o app entra na ResMed com o seu e-mail e senha para ler as suas noites.
- **Atualizações:** o app consulta o GitHub para saber se há versão nova.
- **Health Connect:** o que você autorizar fica no celular e pode ser lido por outros apps que você permitir.
- **Exportar e compartilhar:** arquivos e relatórios vão só para onde você mandar.

## Apagar

Desinstalar o app remove os dados guardados por ele no celular. Exportações, o Health Connect e a cópia no Drive são apagados à parte.

## Contato

Abra uma [issue no repositório](https://github.com/ChrnX0/Health-Traxk/issues).

---

**English summary.** Health-Traxk has no server of its own, no ads and no analytics of its own. Data stays on the phone. The optional Google Drive backup uploads a password-encrypted copy to the app's own private Drive folder (`drive.appdata` scope) and nothing else is read from Drive. Use of information received from Google APIs adheres to the Google API Services User Data Policy, including the Limited Use requirements. Other optional connections are Open-Meteo (location for weather), an AI provider you choose with your own key, ResMed myAir, and GitHub (update checks). Google’s ML Kit library, used for on-device Gemini Nano, sends Google device, app and performance measures, never the text asked or answered.
