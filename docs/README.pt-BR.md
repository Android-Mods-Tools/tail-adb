# Tail ADB

[日本語](../README.md) · [English](../README.en.md) · [한국어](README.ko.md) · [简体中文](README.zh-CN.md) · [繁體中文](README.zh-TW.md) · [Русский](README.ru.md) · Português (Brasil) · [Bahasa Indonesia](README.id.md) · [Türkçe](README.tr.md) · [Español](README.es.md)

O Tail ADB cria **um listener ADB independente acessível apenas pelo Tailscale** em um dispositivo Android com root. Funciona em Wi-Fi ou dados móveis com a **Depuração por Wi-Fi** do Android desativada.

O Tail ADB verifica a VPN Tailscale do usuário Android selecionado e vincula seu listener a essa interface e ao endereço IPv4 Tailscale do dispositivo, mantendo-o fora da rede local (LAN).

## Requisitos

- **Android 11 (API 30) a Android 18+ (API 38+), somente ARM64 (`arm64-v8a`)**. O Tail ADB verifica a compatibilidade do daemon ADB e da biblioteca de autenticação na inicialização.
- KernelSU com suporte a `su --ksu-no-new-privs` para impedir reescalonamento de privilégios. Testes em dispositivos usaram os códigos de versão `32664` e `32680`.
- Tailscale instalado no Android e no PC, com o dispositivo acessível pelo PC na mesma tailnet.
- Android Platform Tools (`adb`) no PC.

Não exige Xposed, LSPosed nem escopos do Vector. O Tail ADB não desbloqueia bootloader, não faz root nem realiza login no Tailscale.

## Instalação e atualizações

- Baixe e instale o APK assinado com chave de lançamento dedicada em [GitHub Releases](https://github.com/Android-Mods-Tools/tail-adb/releases).
- No Android 15 ou superior, também é possível instalar e atualizar pelo [Android Mods Manager](https://github.com/Android-Mods-Tools/AndroidModsManager).

Se você já tiver uma conexão ADB pelo PC, também pode instalar ou atualizar com:

```sh
adb install -r TailAdb-<version>-release.apk
```

Na primeira abertura, o Tail ADB solicita acesso root automaticamente. Se você recusar, toque no erro para ver as instruções em **Detalhes**, autorize o Tail ADB no gerenciador de root, volte ao app e toque em **Iniciar ADB**.

## Primeira conexão

1. Conecte o dispositivo Android e o PC ao Tailscale.
2. Por padrão, o Tail ADB usa o usuário Android atual. Se o Tailscale rodar em outro usuário (como perfil de trabalho), selecione-o em **Configurações → Usuário da VPN Tailscale**.
3. Em **Conexão**, toque em **Iniciar ADB**. A porta padrão é `5555` e pode ser alterada entre `1024` e `65535` enquanto o listener estiver parado.
4. Toque em **Copiar comando** e execute no PC. O exemplo abaixo usa valores ilustrativos; utilize o endereço e a porta exibidos no app:

```sh
adb connect 100.64.0.10:5555
```

Conexões de hosts não aprovados são encerradas imediatamente. Sem outros hosts conectados, o app exibe o IP Tailscale do PC e **aguardando aprovação do shell**. Confira o IP, ative **Permitir shell ADB** e execute o comando novamente após o reinício do listener. Para cadastrar outro PC, desconecte primeiro os hosts ativos.

O listener continua ativo sem notificação persistente quando você fecha a interface do app. Toque em **Parar** para encerrar.

### Economize bateria quando o ADB estiver inativo (recomendado)

Se você deixar o PC conectado ao ADB pela rede, ele poderá continuar enviando dados para manter a conexão mesmo quando você não estiver executando comandos. Isso ocorre principalmente no Windows e pode impedir que o dispositivo Android entre em repouso, aumentando o consumo de bateria.

Instale o [ADB Idle Guard](https://github.com/Android-Mods-Tools/adb-idle-guard) no PC com macOS, Debian, Ubuntu ou Windows. Ele só encerra a conexão quando o ADB fica inativo e a restabelece automaticamente no próximo comando `adb`. Assim, você economiza bateria sem mudar os comandos que já usa.

No celular, toque em **Conexão → Copiar link** no Tail ADB para copiar o link do GitHub e enviá-lo ao PC.

## Permissões por host e autenticação

Conceder root ao Tail ADB não dá acesso shell a hosts não aprovados. Toda sessão ADB começa como usuário `shell` (UID 2000), mesmo em PCs autorizados para elevação root:

```text
uid=2000(shell) ... context=u:r:shell:s0
```

As operações de rede dentro do shell ADB executam em um namespace de rede separado, isolado do tráfego normal de aplicativos.

Gerencie permissões por IP Tailscale em **Configurações → Hosts autorizados** (até 32 hosts). Alterar permissões em execução reinicia o listener e desconecta todos os hosts. **Um novo shell só pode usar `su` se todos os hosts conectados tiverem permissão de root.** Se um host apenas com shell desconectar, abra um novo shell para aplicar as permissões atualizadas.

| Ação | Resultado |
| --- | --- |
| Ativar **Permitir elevação para root** e confirmar o diálogo | Concede acesso shell e permissão para solicitar root. |
| Desativar **Permitir elevação para root** | Mantém o acesso shell ativado. |
| Desativar **Permitir shell ADB** | Revoga também o acesso root. |

Por padrão, a aprovação verifica o IP Tailscale de origem. Para exigir também uma chave ADB já registrada no Android, pare o listener e ative **Configurações → Exigir também chave ADB aprovada pelo Android**.

Para parear por código ou QR code, acesse **Diagnóstico → Abrir opções do desenvolvedor** e escolha **Depuração por Wi-Fi**. O Android gerencia separadamente a conexão padrão e suas permissões.

## Depuração por Wi-Fi do Android

Para economizar bateria, o Tail ADB desativa a depuração por Wi-Fi do Android uma vez ao iniciar ou retomar o listener. **Isso desconecta sessões ADB por Wi-Fi nativas.** Para manter ambas ativas, desative o desligamento automático em **Configurações** antes de iniciar. Alterar essa opção reinicia um listener ativo; após atualizar de versão anterior, pare e inicie o listener uma vez.

Em **Conexão → Depuração por Wi-Fi**, você pode consultar ou alternar o estado. Se ativada manualmente, permanece ligada na mesma sessão de escuta e volta a ser desativada na próxima reinicialização ou recuperação após queda do Tailscale. Parar o Tail ADB nunca a reativa automaticamente.

Em um PC conectado ao Tail ADB com **elevação para root permitida**, execute com Python 3.10+ e `tailadb_watch.py` (substitua pelo endereço exibido no app):

```sh
python3 tailadb_watch.py --device 100.64.0.10:5555 --wireless-adb-status
python3 tailadb_watch.py --device 100.64.0.10:5555 --enable-wireless-adb
python3 tailadb_watch.py --device 100.64.0.10:5555 --disable-wireless-adb
```

Se estiver usando o servidor dedicado de recuperação, acrescente `--server-port <porta>`. O comando executa sobre a conexão ADB autenticada e mostra `adb_wifi_enabled` e a porta TLS do Android quando disponível.

## Verificação de compatibilidade e diagnóstico

Ao iniciar, o Tail ADB verifica o daemon ADB Mainline ou de fábrica (`adbd`) e sua biblioteca de autenticação (`libadbd_auth.so`). **Diagnóstico → Executar diagnóstico** exibe ambos os hashes SHA-256, status de root, conexão Tailscale selecionada, status do listener e eventuais erros sem reiniciar o listener.

### Condições para início normal

Quando ambos os hashes SHA-256 e o nível de API coincidem com um perfil fixo, ele tem prioridade. Exemplos verificados incluem o [arrows We2 Plus M08](compatibility/arrows-m08.md) no Android 16 (`W1VH36H.80-34-2-2-1-12-4`) e o Mainline ADB `373041180` e `373041560` no SM-S948Q com Android 17.

Se o par não estiver registrado ou o nível de API divergir, o app executa duas verificações a partir da API 30 (incluindo API 38+):

1. **Auditoria dinâmica de ABI ELF64** — Verifica se ambos são binários ELF64 válidos para o dispositivo, se `adbd` depende de `libadbd_auth.so` e `libc.so`, se importa as 6 funções obrigatórias e se todos os imports `adbd_auth_*` estão entre as 16 funções interceptadas por `libtailadb_policy.so`.
2. **Verificação isolada de versão** — Somente após aprovação na auditoria dinâmica, executa `adbd --version` como UID/GID 2000 com criação de sockets bloqueada. Obter a versão em até 1,5 s permite início normal (`ABI_AUDITED`), exibindo um perfil como `API 38 / Mainline ABI audited`.

**A auditoria ELF e a verificação de versão por si sós não garantem tipos de argumentos nem conexão em dispositivo físico.** O suporte até Android 18 Beta 1 baseia-se na análise de imagens ARM64 oficiais; o isolamento e a autenticação são verificados separadamente ao iniciar o listener.

### Notificações de framework em versões mais novas do ADB

Em versões como Android 17.2, Canary e Android 18 Beta 1, `libadbd_auth.so` exporta `adbd_auth_send_message`. A biblioteca `libtailadb_policy.so` intercepta referências global e weak, valida processo chamador, contexto de autenticação e consistência entre ponteiro e tamanho dos dados e descarta a notificação unidirecional ao framework, mantendo o contexto próprio do Tail ADB fora da `libadbd_auth.so` real. [Compatibilidade e testes em dispositivos (japonês)](compatibility/android17.md)

### Iniciar ignorando aviso

Em caso de erro de compatibilidade ou aviso de par não verificado, você pode tentar **Conexão → Iniciar ignorando aviso**. **A autenticação pode falhar ou o daemon pode encerrar inesperadamente.** Prossegue somente ao escolher **Iniciar mesmo assim**; fica indisponível se algum arquivo não puder ser lido (`READ_FAILED`).

A vinculação exclusiva ao Tailscale, o isolamento shell em UID 2000 e as restrições de hosts permanecem ativos. A aprovação vale apenas para a sessão atual (incluindo reinícios por mudança de permissões) e nunca se estende ao início automático após o boot.

## Início automático e recuperação de conexão

**Configurações → Iniciar automaticamente** vem ativado por padrão e preserva a escolha quando desativado. Quando o contador de inicialização do Android muda, o Tail ADB tenta iniciar uma vez com as configurações salvas. Paradas manuais no mesmo boot não disparam novo início automático; sem root, exibe erro e para sem repetir solicitações em segundo plano.

- **Conexão → Verificar conexão Tailscale do usuário selecionado** distingue conexão em outro usuário, ausência de conexão e falha na verificação sem alterar configurações.
- Hosts aprovados podem usar até 8 sessões ADB simultâneas; conexões extras aguardam vaga. Conexões a partir do próprio IP Tailscale do telefone são rejeitadas.
- Em estado estável (conectado ou desconectado), o app amplia gradualmente o intervalo de checagens periódicas de VPN e status (`dumpsys`) até 5 minutos para economizar bateria. Mudanças de rede antecipam a checagem; mantendo a mesma VPN Tailscale válida, o listener permanece ativo.
- Se a VPN do usuário selecionado deixar de ser verificada, o listener fecha e tenta novamente em intervalos crescentes até restabelecer a escuta. Comandos em andamento durante a queda podem ser interrompidos.

### Recuperação opcional no PC

Se o TCP conectar mas o ADB parar de responder, use `tailadb_watch.py` no PC (requer Python 3.10+ e Android Platform Tools recente):

1. Salve `tailadb_watch.py` dos anexos do release ou de `tools/tailadb_watch.py`.
2. Desconecte o dispositivo do servidor ADB comum.
3. Escolha **Conexão → Copiar comando de recuperação do PC** e execute no diretório do script:

```sh
python3 tailadb_watch.py --device 100.64.0.10:5555
```

O script inicia um servidor ADB local dedicado, mostra o prefixo `adb -P <port> -s <device>` e reinicia apenas esse servidor caso a reconexão não resolva. O servidor ADB padrão nunca é parado; use Ctrl+C para sair.

A porta TCP de status é a seguinte à porta ADB (ou `65534` quando o ADB usa `65535`) e aceita leitura via Tailscale apenas de hosts com shell aprovado. Se não puder ser aberta, o ADB continua funcionando, mas a recuperação no PC fica desativada.

## Idiomas suportados e aparência

O Tail ADB oferece suporte a todos os 10 idiomas. Você pode seguir o idioma do sistema ou escolher um idioma exclusivo para o Tail ADB usando **tanto o seletor de idioma no aplicativo** (**Configurações → Idioma do aplicativo**) quanto **as configurações de idioma por aplicativo do Android 13+** (`android:localeConfig`):

- 日本語 (`ja`)
- English (`en`)
- 한국어 (`ko`)
- 简体中文 (`zh-CN`)
- 繁體中文 (`zh-TW`)
- Русский (`ru`)
- Português (Brasil) (`pt-BR`)
- Bahasa Indonesia (`id`)
- Türkçe (`tr`)
- Español (`es`)

Ative **Configurações → Material You** para adaptar a interface Material 3 às cores do papel de parede (Dynamic Color). Quando desativado ou sem suporte, o app usa o tema azul padrão.

## Licenças e desenvolvimento

O Tail ADB é distribuído sob a [MIT License](../LICENSE) e não é um aplicativo oficial da Tailscale.

**Configurações → Licenças** lista o aplicativo e suas bibliotecas de código aberto com busca por nome, licença ou ID e cópia do texto da licença e avisos. As informações de dependências também estão em [THIRD_PARTY_NOTICES.md](../THIRD_PARTY_NOTICES.md).

Para reduzir o tamanho do APK, compilações de lançamento usam otimização e redução de recursos R8, incluem bibliotecas nativas apenas para `arm64-v8a` e mantêm somente os 10 idiomas suportados (`en`, `ja`, `ko`, `zh-rCN`, `zh-rTW`, `ru`, `pt-rBR`, `in`, `tr`, `es`).

[Guia do desenvolvedor (japonês)](development.md) · [Ambiente de build](build-environment.md) · [Estilo de código (japonês)](source-style.md)

## Apoie o desenvolvimento

Se este projeto é útil para você, considere apoiar meu trabalho pelo [GitHub Sponsors](https://github.com/sponsors/ryuya0124).

[![Apoie o desenvolvimento](https://img.shields.io/badge/Sponsor-EA4AAA?style=for-the-badge&logo=githubsponsors&logoColor=white)](https://github.com/sponsors/ryuya0124)
