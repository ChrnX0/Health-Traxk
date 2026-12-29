# Compatibilidade com a Band 10

O objetivo é cobrir as funções do Mi Fitness que se aplicam à Band 10. As funções abaixo dependem do que cada variante e firmware responde.

| Função | Estado no Health-Traxk | Próxima comparação em hardware |
| --- | --- | --- |
| Atividade e saúde | Histórico local de passos, distância, calorias, frequência cardíaca, SpO₂, sono, estresse e HRV derivada quando há intervalos adequados. Configurações de monitoramento aparecem quando a pulseira oferece o dado. | Comparar cobertura horária, fuso, cochilos e o dia em andamento contra o Mi Fitness. |
| Exercício | Histórico de treinos, frequência cardíaca, GPS assistido pelo celular, exportação de rota e integração com Conexão Saúde. | Conferir corrida, ciclismo e natação individualmente. Quantificar diferenças em voltas, braçadas, cadência, calorias e métricas de treino. |
| Conexão Saúde | Exporta registros autorizados, incluindo calorias ativas, o peso, a gordura, o metabolismo basal e a pressão da balança e do medidor Omron lidos por Bluetooth, e o peso e a altura digitados no perfil. Apaga de lá o que enviou de sono e treinos quando a pessoa pede. Lê 36 tipos de outros apps, com mudanças e exclusões, quando autorizado. | Confirmar reenvio sem duplicatas e comparação das agregações em um celular real. |
| CPAP da ResMed | Lê as noites do AirSense 11 direto por Bluetooth, ou as da conta do myAir: resumo, pausas com hora, máscara e vazamento, junto das fases do sono da pulseira. A ResMed não oferece nenhum dos dois caminhos oficialmente. Desligado até a pessoa parear o aparelho ou entrar na conta. | Parear um AirSense 11, comparar três noites com o app myAir e conferir se as horas das pausas combinam com o sono da pulseira. |
| Balança HBF-222T e medidor de pressão HEM-6232T da Omron | Lê os dois direto por Bluetooth, sem o OMRON connect: cada medida com a hora do aparelho, os avisos do medidor e o aviso de relógio errado. O último peso vale no perfil e na pulseira, e a pressão aparece em Hoje, com a média de 7 dias ao lado do limite das diretrizes brasileiras, uma semana de medidas com lembrete e um relatório em PDF. O peso e a gordura têm uma tendência, com o quanto ela mudou e desde quando. Desligado até a pessoa parear. Do Android 12 em diante, cada um também pode ser lido sozinho quando chama, com o app fechado, se a pessoa ligar. | Parear cada um, comparar as medidas e os avisos com o visor, ver se a leitura de outro dia dispensa parear de novo e se cada um chama o celular por conta própria depois de medir. |
| Uso diário | Alarmes, tarefas, relógios mundiais, notificações, clima, música, mostradores e ajustes de tela estão implementados para as capacidades detectadas. | Verificar cada função na variante e no firmware do usuário. |
| Xiaomi | O primeiro pareamento usa o Mi Fitness. O catálogo online, os relatórios proprietários, a sincronização em nuvem Xiaomi e a atualização oficial da pulseira ainda não têm paridade. | Priorizar diferenças que afetam o uso diário e registrar comportamento por modelo. |

## Meta de paridade

A comparação considera funções aplicáveis à Smart Band 10. Algumas páginas anunciam recursos para vários relógios. Uma função entra como validada quando passar na Band 10 com variante e firmware registrados. Código existente ou um APK compilado indicam disponibilidade para teste.

| Referência | Meta por área | No Health-Traxk | O que falta comprovar ou implementar |
| --- | --- | --- | --- |
| [Mi Fitness](https://www.mi.com/uk/product/xiaomi-smart-band-10/) | Sono, respiração, saúde ao longo do dia, ciclo, treinos e ajustes completos, catálogo de mostradores e atualização oficial | Histórico local, controles de monitoramento, sono com estágios, métricas de treino onde presentes, mostradores e apps locais | Comparar treinos por modalidade, inclusive natação, cobertura respiratória, relatórios e plano de sono, catálogo e atualização oficial |
| [Notify for Xiaomi](https://play.google.com/store/apps/details?id=com.mc.xiaomi1) | Configuração por app e contato, perfis e filtros, ações e integrações externas, navegação e exportação | Notificações, chamadas do telefone e de outros apps, horários silenciosos, mostradores, GPS, Conexão Saúde, GPX, TCX e FIT. Evento de sincronização para Tasker e webhooks HTTPS | Validar os eventos em Tasker e Home Assistant e comparar atalhos, respostas, perfis, vibrações e navegação em OsmAnd e Komoot |
| [Gadgetbridge](https://gadgetbridge.org/gadgets/wearables/xiaomi/#mi-band-10) | Sincronização local e recursos diários independentes do app do fabricante após o pareamento | Armazenamento local, alarmes, mídia, clima, notificações, mostradores e controles de saúde disponíveis na variante | Comparar os controles da mesma versão do firmware, reconexão e restauração após trocar de celular |
| [Freeband](https://github.com/cobanov/freeband) | Exportações CSV e JSON, histórico local, tendências pessoais, notificações de resumo e webhooks | CSV e JSON com 14 tabelas, uma delas (`days_as_shown`) com cada dia como as telas mostram, VFC noturna derivada, referência pessoal de duração e horário do sono, cobertura de medições, tendências de treino e notificação matinal opcional (081) | Webhooks opcionais e comparação com a variante exata da Band 10 |
| [BandNav](https://github.com/minhngoc2512/bandnav) | Navegação curva a curva no pulso, vibrações configuráveis e rotas planejadas no celular | Pacote Navegação incorporado ao APK e integração com as instruções do Google Maps | Testar instalação, reconexão, chegada e vibrações em uma Band 10. Planejamento de rotas dentro do app e personalização do mapa ainda faltam |
| [Band10 Toolkit](https://github.com/utsabfdahal/band10-toolkit) | Editor, prévia, importação e geração de mostradores, inclusive tela sempre ativa | Instalação de mostradores locais e visualização dos disponíveis | Editor e prévia completos no celular e validação da tela sempre ativa por variante |

### Roteiro de validação

1. **Saúde e exportação.** Com uma noite e um treino gravados, exportar JSON, verificar unidades, timestamps, fuso e chaves entre sessões e amostras. Comparar com a tela e com a Conexão Saúde.
2. **Navegação e QR.** Instalar os pacotes que vêm no APK usando uma Band 10. Abrir um QR de teste e ler com outro aparelho. Seguir uma rota curta, verificar instrução e chegada, perder o alcance e reconectar. Registrar modelo, firmware e qualquer erro de instalação.
3. **Paridade por função.** Repetir a mesma ação no concorrente e no Health-Traxk, com apenas um cliente conectado de cada vez. Marcar diferenças por campo, comportamento e consumo de bateria.

### Critérios de qualidade do app

- **Leitura.** Conferir Hoje, Histórico, Treinos, Controle e as páginas de detalhe em PT-BR, nos temas claro e escuro e com fonte ampliada. Em um dia sem dados, a interface precisa mostrar a ausência sem inventar valores.
- **Origem.** Distinguir frequência cardíaca ao vivo de uma leitura anterior, pontuação de sono estimada da registrada na pulseira e peso importado de outra fonte.
- **Sincronização.** A perda de alcance e a volta da pulseira devem manter o histórico disponível. Testar reconexão com a tela bloqueada e registrar a duração. Revogar e restaurar as permissões da Conexão Saúde deve deixar visível o estado do envio sem duplicar registros.
- **Pulseira.** Conferir comandos, bateria, apps e versão contra o que o dispositivo realmente reporta. Registrar modelo e revisão antes de avaliar instalação de firmware.

## Firmware personalizado

A aba Controle, em **Conexão e dados**, mostra a versão informada pelo dispositivo. O app ainda não grava firmware. A demonstração pública BEST1503 usa acesso serial à placa. Atualização pelo telefone precisa de um transporte aceito pela variante, uma imagem autorizada para aquele hardware e um caminho de recuperação demonstrado em bancada.

A página pública da Xiaomi descreve a Band 10 e a integração com o Mi Fitness. A versão que a Xiaomi oferece para uma unidade deve ser conferida no app oficial com a variante e a região da unidade registradas. [Xiaomi Smart Band 10](https://www.mi.com/global/product/xiaomi-smart-band-10/)

Antes de oferecer instalação, validar identificação da placa e revisão, integridade da imagem, energia disponível, interrupção durante a transferência e restauração com dados da unidade preservados. A interface deve informar o modelo-alvo e o estado real de cada etapa. O procedimento de bancada precisa ser reproduzível antes de testar em uma pulseira de uso diário.
