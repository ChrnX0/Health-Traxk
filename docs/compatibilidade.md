# Compatibilidade com a Band 10

O objetivo é cobrir as funções do Mi Fitness que se aplicam à Band 10. As funções abaixo dependem do que cada variante e firmware responde.

| Função | Estado no Health-Traxk | Próxima comparação em hardware |
| --- | --- | --- |
| Atividade e saúde | Histórico local de passos, distância, calorias, frequência cardíaca, SpO₂, sono, estresse e HRV derivada quando há intervalos adequados. Configurações de monitoramento aparecem quando a pulseira oferece o dado. | Comparar cobertura horária, fuso, cochilos e o dia em andamento contra o Mi Fitness. |
| Exercício | Histórico de treinos, frequência cardíaca, GPS assistido pelo celular, exportação de rota e integração com Conexão Saúde. | Conferir corrida, ciclismo e natação individualmente. Quantificar diferenças em voltas, braçadas, cadência, calorias e métricas de treino. |
| Conexão Saúde | Exporta registros autorizados, incluindo calorias ativas e totais como tipos distintos. Lê o peso mais recente quando autorizado. | Confirmar reenvio sem duplicatas e comparação das agregações em um celular real. |
| Uso diário | Alarmes, tarefas, relógios mundiais, notificações, clima, música, mostradores e ajustes de tela estão implementados para as capacidades detectadas. | Verificar cada função na variante e no firmware do usuário. |
| Xiaomi | O primeiro pareamento usa o Mi Fitness. O catálogo online, os relatórios proprietários, a sincronização em nuvem Xiaomi e a atualização oficial da pulseira ainda não têm paridade. | Priorizar diferenças que afetam o uso diário e registrar comportamento por modelo. |

## Firmware personalizado

A aba Pulseira mostra a versão informada pelo dispositivo. O app ainda não grava firmware. A demonstração pública BEST1503 usa acesso serial à placa. Atualização pelo telefone precisa de um transporte aceito pela variante, uma imagem autorizada para aquele hardware e um caminho de recuperação demonstrado em bancada.

Antes de oferecer instalação, validar identificação da placa e revisão, integridade da imagem, energia disponível, interrupção durante a transferência e restauração com dados da unidade preservados. A interface deve informar o modelo-alvo e o estado real de cada etapa. O procedimento de bancada precisa ser reproduzível antes de testar em uma pulseira de uso diário.
