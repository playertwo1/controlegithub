# ControleGitHub v2.14.1

## Correções
- **Login OAuth (Device Flow):** o fluxo de autorização agora sobrevive a restrições de rede em segundo plano (`IOException` transitório no polling enquanto o usuário autoriza no navegador) e ao ciclo de vida da `MainActivity` (`DeviceSignInController` no `AppSessionRuntime` + `launchMode="singleTop"`).
