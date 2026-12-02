import { useMemo, useState } from 'react';
import { Check, Copy } from 'lucide-react';

type GpuBackendId = 'opengl_vulkan_hybrid' | 'vulkan' | 'opengl_es' | 'software_cpu';
type WineRendererId = 'dxvk_vulkan' | 'wined3d_zink' | 'virgl_opengl' | 'software_gdi';

const GPU_BACKENDS: Array<{ id: GpuBackendId; label: string; env: string }> = [
  {
    id: 'opengl_vulkan_hybrid',
    label: 'Híbrido: OpenGL ES 3.2 + Vulkan (Zink/EGL)',
    env: 'LIBGL_ALWAYS_SOFTWARE=0 EGL_PLATFORM=wayland MESA_GLES_VERSION_OVERRIDE=3.2 MESA_LOADER_DRIVER_OVERRIDE=zink GALLIUM_DRIVER=zink ZINK_DESCRIPTORS=lazy GGML_VK_VISIBLE_DEVICES=0',
  },
  {
    id: 'vulkan',
    label: 'Vulkan Hardware (Adreno/Mali ICD + Zink)',
    env: 'LIBGL_ALWAYS_SOFTWARE=0 MESA_LOADER_DRIVER_OVERRIDE=zink GALLIUM_DRIVER=zink ZINK_DESCRIPTORS=lazy GGML_VK_VISIBLE_DEVICES=0',
  },
  {
    id: 'opengl_es',
    label: 'OpenGL ES 3.2 (EGL / VirGL Wayland)',
    env: 'LIBGL_ALWAYS_SOFTWARE=0 EGL_PLATFORM=wayland MESA_GLES_VERSION_OVERRIDE=3.2 GALLIUM_DRIVER=virpipe',
  },
  {
    id: 'software_cpu',
    label: 'Software CPU (Mesa llvmpipe)',
    env: 'LIBGL_ALWAYS_SOFTWARE=1 GALLIUM_DRIVER=llvmpipe',
  },
];

const WINE_RENDERERS: Array<{ id: WineRendererId; label: string; env: string }> = [
  {
    id: 'dxvk_vulkan',
    label: 'DXVK (DirectX 9/10/11 -> Vulkan)',
    env: 'WINEPREFIX=/root/.wine WINEARCH=win64 WINEDLLOVERRIDES="d3d11,d3d10core,dxgi,d3d9=n,b" DXVK_HUD=fps,devinfo BOX64_DYNAREC=1 BOX64_DYNAREC_BIGBLOCK=1',
  },
  {
    id: 'wined3d_zink',
    label: 'WineD3D OpenGL -> Zink Vulkan',
    env: 'WINEPREFIX=/root/.wine WINEARCH=win64 MESA_LOADER_DRIVER_OVERRIDE=zink GALLIUM_DRIVER=zink BOX64_DYNAREC=1',
  },
  {
    id: 'virgl_opengl',
    label: 'WineD3D -> VirGL OpenGL ES 3.2',
    env: 'WINEPREFIX=/root/.wine WINEARCH=win64 GALLIUM_DRIVER=virpipe MESA_GLES_VERSION_OVERRIDE=3.2 BOX64_DYNAREC=1',
  },
  {
    id: 'software_gdi',
    label: 'Software / Wine GDI (llvmpipe)',
    env: 'WINEPREFIX=/root/.wine WINEARCH=win64 LIBGL_ALWAYS_SOFTWARE=1 GALLIUM_DRIVER=llvmpipe BOX64_DYNAREC=1',
  },
];

const RESOLUTIONS = ['1280x720', '1600x900', '1920x1080', '800x600'];

export function WineConfigurator() {
  const [exeName, setExeName] = useState('winecfg');
  const [gpuId, setGpuId] = useState<GpuBackendId>('opengl_vulkan_hybrid');
  const [rendererId, setRendererId] = useState<WineRendererId>('dxvk_vulkan');
  const [resolution, setResolution] = useState('1280x720');
  const [actionMode, setActionMode] = useState<'run' | 'install'>('run');
  const [copied, setCopied] = useState(false);

  const generatedScript = useMemo(() => {
    const gpu = GPU_BACKENDS.find((g) => g.id === gpuId) ?? GPU_BACKENDS[0];
    const renderer = WINE_RENDERERS.find((r) => r.id === rendererId) ?? WINE_RENDERERS[0];
    const target = exeName.trim() || 'winecfg';

    if (actionMode === 'install') {
      return `pkg update -y >/dev/null 2>&1 || true
command -v proot >/dev/null 2>&1 || pkg install -y proot wget curl tar xz-utils unzip
UBUNTU_ROOT="$HOME/ubuntu-rootfs"
[ -d "/data/data/com.termux/files/usr/var/lib/proot-distro/installed-rootfs/ubuntu/bin" ] && UBUNTU_ROOT="/data/data/com.termux/files/usr/var/lib/proot-distro/installed-rootfs/ubuntu"
BIND_ARGS="-b /dev -b /proc -b /sys"
[ -r /sdcard ] && BIND_ARGS="$BIND_ARGS -b /sdcard:/sdcard"
proot --link2symlink -0 -r "$UBUNTU_ROOT" $BIND_ARGS -w /root /usr/bin/env -i \\
  HOME=/root TMPDIR=/tmp DEBIAN_FRONTEND=noninteractive \\
  ${gpu.env} \\
  ${renderer.env} WINEDROID_RES=${resolution} \\
  PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin \\
  /bin/bash -lc '
    apt-get update && apt-get install -y wine wine64 cabextract winetricks mesa-vulkan-drivers libvulkan1 x11-apps xterm xvfb curl wget unzip ca-certificates &&
    (apt-get install -y box64 || true) &&
    wine --version && wineboot --init || true
  '`;
    }

    return `pkg update -y >/dev/null 2>&1 || true
command -v proot >/dev/null 2>&1 || pkg install -y proot wget curl tar
UBUNTU_ROOT="$HOME/ubuntu-rootfs"
[ -d "/data/data/com.termux/files/usr/var/lib/proot-distro/installed-rootfs/ubuntu/bin" ] && UBUNTU_ROOT="/data/data/com.termux/files/usr/var/lib/proot-distro/installed-rootfs/ubuntu"
BIND_ARGS="-b /dev -b /proc -b /sys"
[ -r /sdcard ] && BIND_ARGS="$BIND_ARGS -b /sdcard:/sdcard"
mkdir -p "$HOME/WaylandDroid/wine-apps"
BIND_ARGS="$BIND_ARGS -b $HOME/WaylandDroid:/mnt/waylanddroid"
proot --link2symlink -0 -r "$UBUNTU_ROOT" $BIND_ARGS -w /mnt/waylanddroid/wine-apps /usr/bin/env -i \\
  HOME=/root TMPDIR=/tmp WAYLAND_DISPLAY=wayland-0 DISPLAY=:0 \\
  ${gpu.env} \\
  ${renderer.env} WINEDROID_RES=${resolution} \\
  PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin \\
  /bin/bash -lc '
    TARGET="${target}"
    [ -f "/mnt/waylanddroid/wine-apps/${target}" ] && TARGET="/mnt/waylanddroid/wine-apps/${target}"
    wine explorer /desktop=WineDroid,${resolution} "$TARGET"
  '`;
  }, [actionMode, exeName, gpuId, rendererId, resolution]);

  const handleCopy = async () => {
    try {
      await navigator.clipboard.writeText(generatedScript);
      setCopied(true);
      setTimeout(() => setCopied(false), 1800);
    } catch {
      // clipboard blocked
    }
  };

  return (
    <div className="space-y-6">
      <div className="border-b border-slate-800 pb-5">
        <h2 className="text-xl font-semibold text-slate-100">
          Gerador de Execução Wine + Box64 + DXVK
        </h2>
        <p className="mt-1 text-sm text-slate-400">
          Espelha exatamente o código Kotlin adicionado em UbuntuContainerManager.kt para testar comandos de container PRoot e variáveis gráficas antes de rodar no aparelho.
        </p>
      </div>

      <div className="grid grid-cols-1 gap-6 lg:grid-cols-12 items-start">
        <div className="lg:col-span-5 space-y-4 rounded-lg border border-slate-800 bg-[#0F172A] p-5">
          <div>
            <label className="block text-xs font-medium text-slate-300 mb-1.5">
              Modo do Script
            </label>
            <div className="grid grid-cols-2 gap-1 rounded-md bg-slate-950 p-1 border border-slate-800">
              <button
                type="button"
                onClick={() => setActionMode('run')}
                className={`px-3 py-2 text-xs font-medium rounded transition-colors whitespace-nowrap ${
                  actionMode === 'run'
                    ? 'bg-[#EA580C] text-white'
                    : 'text-slate-400 hover:text-slate-200'
                }`}
              >
                Executar .exe
              </button>
              <button
                type="button"
                onClick={() => setActionMode('install')}
                className={`px-3 py-2 text-xs font-medium rounded transition-colors whitespace-nowrap ${
                  actionMode === 'install'
                    ? 'bg-[#EA580C] text-white'
                    : 'text-slate-400 hover:text-slate-200'
                }`}
              >
                Instalar Runtime
              </button>
            </div>
          </div>

          {actionMode === 'run' && (
            <div>
              <label htmlFor="exe-input" className="block text-xs font-medium text-slate-300 mb-1.5">
                Alvo Windows (.exe / .msi ou comando)
              </label>
              <input
                id="exe-input"
                type="text"
                value={exeName}
                onChange={(e) => setExeName(e.target.value)}
                placeholder="winecfg, notepad.exe ou app.exe"
                className="w-full rounded-md border border-slate-700 bg-slate-950 px-3 py-2 text-sm font-mono text-slate-100 focus:border-[#EA580C] focus:outline-none"
              />
            </div>
          )}

          <div>
            <label htmlFor="renderer-select" className="block text-xs font-medium text-slate-300 mb-1.5">
              Renderer DirectX / Wine
            </label>
            <select
              id="renderer-select"
              value={rendererId}
              onChange={(e) => setRendererId(e.target.value as WineRendererId)}
              className="w-full rounded-md border border-slate-700 bg-slate-950 px-3 py-2 text-sm text-slate-100 focus:border-[#EA580C] focus:outline-none"
            >
              {WINE_RENDERERS.map((r) => (
                <option key={r.id} value={r.id}>
                  {r.label}
                </option>
              ))}
            </select>
          </div>

          <div>
            <label htmlFor="gpu-select" className="block text-xs font-medium text-slate-300 mb-1.5">
              Backend GPU do Container
            </label>
            <select
              id="gpu-select"
              value={gpuId}
              onChange={(e) => setGpuId(e.target.value as GpuBackendId)}
              className="w-full rounded-md border border-slate-700 bg-slate-950 px-3 py-2 text-sm text-slate-100 focus:border-[#EA580C] focus:outline-none"
            >
              {GPU_BACKENDS.map((g) => (
                <option key={g.id} value={g.id}>
                  {g.label}
                </option>
              ))}
            </select>
          </div>

          <div>
            <label htmlFor="res-select" className="block text-xs font-medium text-slate-300 mb-1.5">
              Resolução Desktop Virtual
            </label>
            <select
              id="res-select"
              value={resolution}
              onChange={(e) => setResolution(e.target.value)}
              className="w-full rounded-md border border-slate-700 bg-slate-950 px-3 py-2 text-sm font-mono text-slate-100 focus:border-[#EA580C] focus:outline-none"
            >
              {RESOLUTIONS.map((res) => (
                <option key={res} value={res}>
                  {res}
                </option>
              ))}
            </select>
          </div>
        </div>

        <div className="lg:col-span-7 rounded-lg border border-slate-800 bg-[#0F172A] overflow-hidden">
          <div className="flex items-center justify-between border-b border-slate-800 px-4 py-3">
            <span className="text-xs font-medium text-slate-300">
              Script PRoot gerado para Termux / Ubuntu ARM64
            </span>
            <button
              type="button"
              onClick={handleCopy}
              className="inline-flex items-center gap-1.5 rounded-md border border-slate-700 bg-slate-900 px-3 py-1.5 text-xs font-medium text-slate-200 hover:bg-slate-800 transition-colors whitespace-nowrap shrink-0"
            >
              {copied ? <Check className="h-3.5 w-3.5 text-emerald-400" /> : <Copy className="h-3.5 w-3.5" />}
              {copied ? 'Copiado' : 'Copiar Script'}
            </button>
          </div>
          <pre className="overflow-x-auto p-4 text-xs leading-6 font-mono text-slate-200 bg-[#060A13]">
            <code>{generatedScript}</code>
          </pre>
        </div>
      </div>
    </div>
  );
}
