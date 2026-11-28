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

Marque os itens e toque em **🗑 Apagar** (é permanente, não vai pra lixeira). Segure um item para abrir/ver antes.

## Limites do Android (valem para qualquer app sem root)

- `Android/data` e `Android/obb` são bloqueados: o tamanho deles aparece por app na aba Apps.
- Cache de outros apps não pode ser limpo automaticamente: o app abre a tela certa e você toca em "Limpar cache".
- A lixeira da Galeria Samsung fica dentro da Galeria (☰ → Lixeira → Esvaziar).

## Compilar

```
echo "sdk.dir=/caminho/do/android-sdk" > local.properties
./gradlew assembleRelease
```
