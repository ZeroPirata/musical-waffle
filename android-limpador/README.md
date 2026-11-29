# LimpaA54

Analisador de armazenamento para Android (feito para o Samsung Galaxy A54): mostra o que ocupa espaço,
inclusive itens ocultos, e permite visualizar, renomear, mover para o cartão de memória ou excluir.

## Instalar

1. Baixe `apk/LimpaA54.apk` no celular e abra.
2. Se pedir, permita "Instalar apps desconhecidos". Se o Play Protect avisar: "Mais detalhes" → "Instalar mesmo assim".
3. Versões novas instalam por cima da anterior (mesma assinatura).

## Permissões

- **Acesso a todos os arquivos**: necessário para ler todas as pastas, inclusive as ocultas.
- **Acesso aos dados de uso**: mede cada app (instalação, dados, cache) e o último uso.
  Se aparecer "configuração restrita": Configurações → Aplicativos → LimpaA54 → ⋮ → Permitir configurações restritas.

## Telas

| Aba | Conteúdo |
|---|---|
| Resumo | Gráfico de uso, detalhamento de "Sistema e outros", distribuição por tipo (apps, vídeos, imagens…, sistema), potencial de limpeza, equivalência do espaço livre |
| Arquivos | Até 2.000 arquivos, com filtro por tipo e por período (inclui intervalo personalizado) e ordenação por tamanho, data ou nome |
| Pastas | Navegador ordenado por tamanho, com trilha de navegação |
| Apps | Apps por tamanho ou por tempo sem uso → limpar cache/dados, desinstalar; vários de uma vez em fila |
| Limpeza | Grupos recolhíveis: lixeiras ocultas, miniaturas/cache, mídias de mensageiros, duplicados, APKs, itens ocultos, logs, pastas vazias |

### Lista ou grade

Arquivos, Pastas e Limpeza alternam entre lista e grade com miniaturas (fotos, vídeos, capas de áudio, PDFs e ícones de APK).
Na grade, tocar abre o visualizador em tela cheia (deslize para o próximo/anterior); toque longo ou o círculo seleciona.

### Visualizador

Tocar em um item expande a linha com o conteúdo (um por vez): imagens, vídeo e áudio com reprodução,
PDF (1ª página), ZIP (lista de entradas), APK (versão e se já está instalado), pastas (maiores itens)
e texto/log (últimas 25 linhas, numeradas). Também mostra caminho, tamanho em bytes, data e tipo MIME.

### Gerenciar

Todas as listas têm "Selecionar tudo" e "Inverter".

Renomear, mover/copiar para o cartão de memória ou outra pasta (com criação de pasta) e excluir.

**Organizar em lote**: com vários arquivos selecionados, define um prefixo, cria (opcionalmente) uma pasta com esse nome e renomeia tudo como `PREFIXO_001_2024-11-05.ext`, numerado pela data de captura (lida do nome do arquivo, como `IMG_20231105_221133`, ou da data de modificação).
Entre volumes, o app copia, confere o tamanho e só então remove o original.

### Análise salva

A última análise fica gravada em `files/ultima-analise.bin` (armazenamento interno do app) e é recarregada
ao abrir, mesmo que o Android tenha fechado o app em segundo plano. Exclusões, renomeações e movimentações
atualizam o arquivo. O topo mostra a data da análise; use o botão de atualizar para refazer.

## Limites do Android (sem root)

- `Android/data` e `Android/obb` não podem ser lidos; o tamanho aparece por app na aba Apps.
- Cache de outros apps só pode ser limpo pela tela do próprio app (o LimpaA54 abre essa tela).
- A lixeira da Galeria fica dentro da Galeria.
- Desinstalar exige confirmação do sistema para cada app; a fila abre as confirmações em sequência.

## Desenvolvimento

```
echo "sdk.dir=/caminho/do/android-sdk" > local.properties
./gradlew assembleRelease          # APK
./gradlew testReleaseUnitTest      # testes
# capturas de tela (Robolectric): -Dshots=<pasta de saída> [-DroboDir=<pasta com android-all>]
```

Ícones: vetores (SVG/VectorDrawable) em `app/src/main/res/drawable/ic_*.xml`.
