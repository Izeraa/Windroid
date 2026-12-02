# WineDroid

Aplicativo Android independente derivado do projeto WaylandDroid, evoluído para executar **Windows apps (.exe) via Wine + Box64 + DXVK/WineD3D**, **Container Ubuntu 24.04 aarch64 (PRoot)**, **Compositor Wayland nativo em C/JNI** e **modelos LLM locais (.llamafile / .gguf / llama-server)**.

Esta distribuição inclui o módulo Gradle `:common-core` dentro do próprio repositório.

## Estrutura
- `:app` — aplicativo WineDroid (Wine/Box64/DXVK, Ubuntu 24.04 PRoot, shell tradutor aarch64, compositor Wayland C/JNI, controles e integração Termux).
- `:common-core` — contratos de servidor `llamafile` e catálogo de modelos compartilháveis.

## Melhorias incluídas
- **GitHub Actions CI**: aceitação automática de licenças Android SDK/NDK/CMake, verificação prévia de Kotlin (`compileDebugKotlin`), build completo `:app:assembleDebug` e upload garantido do APK com SHA-256.
- **Compositor Wayland C/JNI seguro**: sincronização via `pthread_mutex_t` (elimina race condition / SIGSEGV ao fechar a Activity), `accept()` não-bloqueante de clientes Wayland no socket `wayland-0`, redimensionamento dinâmico (`nativeResizeCompositor`), clique direito real (`BTN_RIGHT`) e indicadores visuais de ponteiro/teclado/clientes.
- **Engine WineDroid (Wine + Box64 + DXVK)**: seletor de renderer (`DXVK Vulkan`, `WineD3D Zink`, `VirGL OpenGL`, `Software GDI`), scanner automático de arquivos `.exe` em `WaylandDroid/`, script de instalação de Wine + Box64 + DXVK no container Ubuntu ARM64 e execução em desktop virtual `1280x720`.
- **Correções de UI Android**: adaptação de texto claro nos `Spinner`s para tema escuro (elimina texto ilegível em modo claro do sistema), sincronização consistente de porta LAN e atualização dos textos para WineDroid.

## Build no GitHub Actions
O workflow `.github/workflows/build-apk.yml` compila automaticamente em todo `push` para `main`/`master` e via `workflow_dispatch`, publicando o artefato `WineDroid-debug-apk`.

## Build local
Requer JDK 17, Gradle 8.10.2, Android SDK 35, NDK `27.0.12077973` e CMake `3.22.1`.
Execute:
```bash
gradle :app:assembleDebug --no-daemon --stacktrace
```
O APK será gerado em `app/build/outputs/apk/debug/app-debug.apk`.
