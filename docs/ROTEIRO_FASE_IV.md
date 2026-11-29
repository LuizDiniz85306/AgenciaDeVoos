# Roteiro de demonstração — Fase IV

Duração planejada: **2 min 50 s**. Grave a tela com uma base fictícia pequena e
deixe previamente abertas as janelas ou arquivos de código que serão mostrados.
Não mostre dados pessoais reais. O vídeo ainda não foi gravado; este documento
é um roteiro, não um link de entrega.

| Tempo | Tela e ação | Fala sugerida |
| --- | --- | --- |
| 0:00–0:15 | Abrir a aplicação e mostrar clientes, voos e check-ins existentes. | “Esta é a Agência de Voos. Nesta fase, acrescentamos backup compactado e pesquisa por nome, preservando as funções anteriores.” |
| 0:15–0:45 | Clicar em **Gerar backup**, escolher destino fora de `dados` e mostrar o resumo em bytes. | “O sistema reúne os arquivos persistentes em um único backup. Huffman compacta os bytes, e a tela mostra o tamanho original, o tamanho final e a redução.” |
| 0:45–1:05 | Alterar um cadastro fictício ou criar um novo check-in após o backup. | “Agora faço uma alteração para comprovar que a restauração recupera o estado anterior.” |
| 1:05–1:40 | Clicar em **Restaurar backup**, selecionar o arquivo, mostrar a confirmação e concluir. | “O arquivo é validado antes da troca. A base atual é preservada caso a restauração falhe.” |
| 1:40–2:05 | Consultar o cadastro restaurado e mostrar **Voos do passageiro** e **Passageiros do voo**. | “Após restaurar, os dados e os índices continuam utilizáveis; os check-ins aparecem nos dois sentidos.” |
| 2:05–2:30 | Em **Gerenciar Clientes**, pesquisar um trecho do nome com letras em outra caixa e limpar o filtro. | “A busca ignora maiúsculas e minúsculas. O KMP usa a tabela LPS para localizar o padrão nos nomes.” |
| 2:30–2:50 | Na IDE, mostrar rapidamente as classes de Huffman e KMP, destacando frequências/árvore/codificação e LPS/busca. | “Aqui estão os algoritmos implementados. O backup usa Huffman para codificar e decodificar bits, e a pesquisa usa KMP, sem uma função pronta de casamento de padrões.” |

Antes de enviar, confira a duração real no arquivo final (limite do enunciado:
**3 minutos**), a legibilidade do código na gravação, a presença das duas
consultas de check-in e o link do vídeo no PDF de entrega.
