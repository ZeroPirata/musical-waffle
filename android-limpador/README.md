# LimpaA54 🤘

App Android para descobrir o que está pesando no celular (feito pensando no Samsung Galaxy A54) e apagar direto pelo app.

## Instalar

1. Baixe `apk/LimpaA54.apk` no celular.
2. Abra o arquivo. Se pedir, permita "Instalar apps desconhecidos" para o navegador / Meus Arquivos.
3. Se o Play Protect avisar, toque em "Mais detalhes" → "Instalar mesmo assim" (o app não é da Play Store).

## Primeiro uso

1. **Acesso a todos os arquivos** – obrigatório para enxergar tudo, inclusive pastas escondidas.
2. **Acesso aos dados de uso** – para ver o tamanho de cada app (app + dados + cache) e há quanto tempo não é usado.
   Se aparecer "configuração restrita": Configurações → Aplicativos → LimpaA54 → ⋮ → *Permitir configurações restritas*.
3. Toque em **Escanear o celular inteiro**.

## Abas

| Aba | O que mostra |
|---|---|
| 📊 Resumo | Espaço livre, quanto dá pra gravar no show, o que ocupa mais (por tipo) |
| 📄 Arquivos | Os 500 maiores arquivos, com filtro por vídeo/foto/áudio/docs/APK/zip |
| 📁 Pastas | Navegador de pastas ordenado por tamanho (inclui pastas escondidas) |
| 📱 Apps | Todos os apps por tamanho → limpar cache/dados ou desinstalar |
| 👻 Lixo e escondidos | Lixeiras escondidas (.trashed), miniaturas/cache, mídias do WhatsApp/Telegram, duplicados, APKs, pastas e arquivos escondidos, logs, pastas vazias |

### Visualizador

Toque num arquivo e a linha abre mostrando o conteúdo, sem sair do app. Só um fica aberto por vez:
- fotos (inclusive GIF animado e HEIC), vídeos e áudios tocam ali mesmo
- PDF mostra a 1ª página, ZIP mostra o que tem dentro, APK diz se o app já está instalado
- texto e logs mostram as **últimas 25 linhas**
- pastas mostram o que tem dentro (as maiores primeiro). Na aba Pastas, **segure** a pasta pra abrir o visualizador.

### Gerenciar

No visualizador, ou com vários itens marcados:
- **✏️ Renomear**
- **📦 Mover/copiar** para o **cartão de memória** ou outra pasta (dá pra criar pasta nova). Entre memória e cartão, o app copia, confere o tamanho e só então apaga o original.
- **🗑 Apagar** (é permanente, não vai pra lixeira)

Marcar: caixinha, ou segurar o item.

## Limites do Android (valem para qualquer app sem root)

- `Android/data` e `Android/obb` são bloqueados: o tamanho deles aparece por app na aba Apps.
- Cache de outros apps não pode ser limpo automaticamente: o app abre a tela certa e você toca em "Limpar cache".
- A lixeira da Galeria Samsung fica dentro da Galeria (☰ → Lixeira → Esvaziar).

## Compilar

```
echo "sdk.dir=/caminho/do/android-sdk" > local.properties
./gradlew assembleRelease
```
