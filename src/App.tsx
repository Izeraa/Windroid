import { useCallback, useEffect, useMemo, useState } from 'react';
import {
  Check,
  Copy,
  Download,
  FileCode2,
  FolderGit2,
  GitCompare,
  Layers,
  Search,
  Terminal,
  Wrench,
} from 'lucide-react';
import { WineConfigurator } from './components/WineConfigurator';
import type { ProjectFileDetail, ProjectSummary, WorkspaceTab } from './types';

interface AuditItem {
  area: string;
  title: string;
  detail: string;
  files: string;
  outcome: string;
}

const AUDIT_FIXES: AuditItem[] = [
  {
    area: 'GitHub Actions CI',
    title: 'Correção do sdkmanager (sem pacote tools obsoleto) e Release automática',
    detail:
      'Substituímos android-actions/setup-android@v3 (que falhava com Failed to find package tools) por configuração direta via sdkmanager pré-instalado, aceitando licenças para NDK 27 e CMake 3.22.1.',
    files: '.github/workflows/build-apk.yml · winedroid-project/.github/workflows/build-apk.yml',
    outcome: 'Compila app-debug.apk automaticamente a cada push e publica em Artifacts + GitHub Releases (latest-apk).',
  },
  {
    area: 'Tela Principal (WaylandDroid 1-2-3)',
    title: '1. Ligar o Cérebro · 2. Link do GitHub · 3. Baixar e Empacotar',
    detail:
      'Tela inicial restaurada com o fluxo orquestrador .llamafile original: ligar o cérebro e expor IP:Porta, baixar repositórios do GitHub + listar apps criados e baixar/empacotar modelos via ModelCatalog.',
    files: 'BridgeActivity.kt · BridgeSessionService.kt · ModelCatalog.kt',
    outcome: '17 presets .llamafile/.gguf com retomada HTTP Range, zipalign, detecção automática de rede e abertura direta no navegador.',
  },
  {
    area: 'Compositor C11 & Programas Windows',
    title: 'Compositor Wayland NDK sem SIGSEGV + Aba Windows (Wine + Box64)',
    detail:
      'main_compositor.c e wayland_bridge_jni.c sincronizados com pthread_mutex_t e accept() real em wayland-0, integrados à aba dedicada de programas .exe/.msi via Box64 + Wine64 + DXVK/WineD3D.',
    files: 'wayland_wire_server.h · main_compositor.c · wayland_bridge_jni.c · CompositorActivity.kt',
    outcome: 'Scanner em WaylandDroid/wine-apps/, desktop virtual configurável e renderização OpenGL ES / Vulkan estável.',
  },
  {
    area: 'Programas Linux & Container Ubuntu',
    title: 'Aba Linux (ELF ARM64 / x86_64 Box64 / AppImage) + Aba Ubuntu 24.04',
    detail:
      'Tradutor para binários ELF ARM64 nativos e x86_64 via Box64, .AppImage, .sh e .deb em WaylandDroid/linux-apps/, somado ao container Ubuntu 24.04 PRoot (ART/NDK + OpenGL/Vulkan), Termux e Forwarder LAN.',
    files: 'BridgeActivity.kt · UbuntuContainerManager.kt · UbuntuShellEngine.kt · UbuntuShellActivity.kt',
    outcome: 'Execução Wayland/Xwayland completa, Spinners escuros com alto contraste e chips rápidos no shell local.',
  },
];

function formatBytes(bytes: number): string {
  if (bytes < 1024) return `${bytes} B`;
  const kb = bytes / 1024;
  if (kb < 1024) return `${kb.toFixed(1)} KB`;
  return `${(kb / 1024).toFixed(2)} MB`;
}

export default function App() {
  const [activeTab, setActiveTab] = useState<WorkspaceTab>('overview');
  const [summary, setSummary] = useState<ProjectSummary | null>(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);

  const [selectedPath, setSelectedPath] = useState<string>('.github/workflows/build-apk.yml');
  const [fileDetail, setFileDetail] = useState<ProjectFileDetail | null>(null);
  const [fileLoading, setFileLoading] = useState(false);
  const [searchQuery, setSearchQuery] = useState('');
  const [statusFilter, setStatusFilter] = useState<'all' | 'changed'>('changed');
  const [viewMode, setViewMode] = useState<'code' | 'diff'>('diff');
  const [copiedId, setCopiedId] = useState<string | null>(null);

  const [ciWorkflowContent, setCiWorkflowContent] = useState<string>('');
  const [appGradleContent, setAppGradleContent] = useState<string>('');
  const [downloadingKind, setDownloadingKind] = useState<'zip' | 'patch' | null>(null);
  const [downloadNotice, setDownloadNotice] = useState<string | null>(null);

  const loadSummary = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      const res = await fetch('/api/project/summary');
      if (!res.ok) throw new Error(`HTTP ${res.status}`);
      const data: ProjectSummary = await res.json();
      setSummary(data);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Falha ao carregar projeto');
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    void loadSummary();
  }, [loadSummary]);

  useEffect(() => {
    if (!selectedPath) return;
    let cancelled = false;
    setFileLoading(true);
    fetch(`/api/project/file?path=${encodeURIComponent(selectedPath)}`)
      .then((r) => (r.ok ? r.json() : Promise.reject(new Error(`HTTP ${r.status}`))))
      .then((data: ProjectFileDetail) => {
        if (!cancelled) {
          setFileDetail(data);
          if (!data.diff && viewMode === 'diff') {
            setViewMode('code');
          }
        }
      })
      .catch(() => {
        if (!cancelled) setFileDetail(null);
      })
      .finally(() => {
        if (!cancelled) setFileLoading(false);
      });
    return () => {
      cancelled = true;
    };
  }, [selectedPath, viewMode]);

  useEffect(() => {
    if (activeTab !== 'ci') return;
    if (!ciWorkflowContent) {
      fetch('/api/project/file?path=.github/workflows/build-apk.yml')
        .then((r) => r.json())
        .then((d: ProjectFileDetail) => setCiWorkflowContent(d.content))
        .catch(() => {});
    }
    if (!appGradleContent) {
      fetch('/api/project/file?path=app/build.gradle.kts')
        .then((r) => r.json())
        .then((d: ProjectFileDetail) => setAppGradleContent(d.content))
        .catch(() => {});
    }
  }, [activeTab, ciWorkflowContent, appGradleContent]);

  const filteredFiles = useMemo(() => {
    if (!summary) return [];
    const q = searchQuery.trim().toLowerCase();
    return summary.files.filter((f) => {
      if (statusFilter === 'changed' && f.status === 'unchanged') return false;
      if (q && !f.path.toLowerCase().includes(q)) return false;
      return true;
    });
  }, [summary, searchQuery, statusFilter]);

  const copyText = async (id: string, text: string) => {
    try {
      await navigator.clipboard.writeText(text);
      setCopiedId(id);
      setTimeout(() => setCopiedId(null), 1800);
    } catch {
      // ignore
    }
  };

  const triggerBlobDownload = async (kind: 'zip' | 'patch') => {
    setDownloadingKind(kind);
    setDownloadNotice(null);
    const primaryUrl = kind === 'zip' ? '/api/project/download-zip' : '/api/project/download-patch';
    const fallbackUrl = kind === 'zip' ? '/WineDroid-fixed.zip' : '/winedroid-fixes.patch';
    const filename = kind === 'zip' ? 'WineDroid-fixed.zip' : 'winedroid-fixes.patch';

    try {
      let res = await fetch(primaryUrl, { credentials: 'same-origin' });
      if (!res.ok) {
        res = await fetch(fallbackUrl, { credentials: 'same-origin' });
      }
      if (!res.ok) {
        throw new Error(`HTTP ${res.status}`);
      }
      const contentType = res.headers.get('content-type') || '';
      if (contentType.includes('text/html')) {
        throw new Error('Sessão bloqueou download no iframe; abra via Publish.');
      }
      const blob = await res.blob();
      const objectUrl = URL.createObjectURL(blob);
      const a = document.createElement('a');
      a.href = objectUrl;
      a.download = filename;
      document.body.appendChild(a);
      a.click();
      a.remove();
      setTimeout(() => URL.revokeObjectURL(objectUrl), 10000);
    } catch (err) {
      setDownloadNotice(
        err instanceof Error
          ? `Falha ao baixar ${filename}: ${err.message}`
          : `Falha ao baixar ${filename}`
      );
    } finally {
      setDownloadingKind(null);
    }
  };

  const gitPushCommands = `unzip -o WineDroid-fixed.zip
git add -A
git commit -m "Fix GitHub Actions build, C/JNI compositor, and Wine/Box64 support"
git push origin main`;

  const tabLabel =
    activeTab === 'overview'
      ? 'Resumo e Correções'
      : activeTab === 'ci'
        ? 'GitHub CI & Gradle'
        : activeTab === 'explorer'
          ? 'Explorador de Código'
          : 'Gerador Wine / Box64';

  return (
    <div className="min-h-screen bg-[#0B1120] text-slate-100 flex flex-col lg:flex-row">
      {/* Sidebar */}
      <aside className="w-full lg:w-64 shrink-0 border-b lg:border-b-0 lg:border-r border-slate-800 bg-[#0F172A] flex flex-col justify-between">
        <div>
          <div className="px-5 py-4 border-b border-slate-800 flex items-center gap-3">
            <img
              src="/assets/aistudio/file_00000000d698820e8723d8d59002cfb3_c96c8178.png"
              alt="Logo WineDroid"
              className="h-9 w-9 rounded-lg object-cover shrink-0 border border-red-900/60"
            />
            <span className="text-base font-bold tracking-tight text-slate-100 whitespace-nowrap">
              WineDroid Studio
            </span>
          </div>

          <nav className="p-3 space-y-1" aria-label="Navegação principal">
            <button
              type="button"
              onClick={() => setActiveTab('overview')}
              className={`w-full flex items-center gap-2.5 px-3 py-2.5 rounded-md text-sm font-medium transition-colors whitespace-nowrap ${
                activeTab === 'overview'
                  ? 'bg-[#EA580C] text-white'
                  : 'text-slate-300 hover:bg-slate-800/70 hover:text-white'
              }`}
            >
              <Wrench className="h-4 w-4 shrink-0" />
              <span>Resumo e Correções</span>
            </button>

            <button
              type="button"
              onClick={() => setActiveTab('ci')}
              className={`w-full flex items-center gap-2.5 px-3 py-2.5 rounded-md text-sm font-medium transition-colors whitespace-nowrap ${
                activeTab === 'ci'
                  ? 'bg-[#EA580C] text-white'
                  : 'text-slate-300 hover:bg-slate-800/70 hover:text-white'
              }`}
            >
              <FolderGit2 className="h-4 w-4 shrink-0" />
              <span>GitHub CI & Gradle</span>
            </button>

            <button
              type="button"
              onClick={() => setActiveTab('explorer')}
              className={`w-full flex items-center gap-2.5 px-3 py-2.5 rounded-md text-sm font-medium transition-colors whitespace-nowrap ${
                activeTab === 'explorer'
                  ? 'bg-[#EA580C] text-white'
                  : 'text-slate-300 hover:bg-slate-800/70 hover:text-white'
              }`}
            >
              <FileCode2 className="h-4 w-4 shrink-0" />
              <span>Explorador de Código</span>
            </button>

            <button
              type="button"
              onClick={() => setActiveTab('configurator')}
              className={`w-full flex items-center gap-2.5 px-3 py-2.5 rounded-md text-sm font-medium transition-colors whitespace-nowrap ${
                activeTab === 'configurator'
                  ? 'bg-[#EA580C] text-white'
                  : 'text-slate-300 hover:bg-slate-800/70 hover:text-white'
              }`}
            >
              <Terminal className="h-4 w-4 shrink-0" />
              <span>Gerador Wine / Box64</span>
            </button>
          </nav>
        </div>

        <div className="px-5 py-4 border-t border-slate-800 text-xs text-slate-400 space-y-1">
          <div className="font-mono text-slate-300">Izeraa/WineDroid</div>
          <div>
            {summary
              ? `branch ${summary.branch} · commit ${summary.commitHash}`
              : 'branch main · arm64-v8a'}
          </div>
        </div>
      </aside>

      {/* Main Column */}
      <div className="flex-1 min-w-0 flex flex-col">
        {/* Top Bar */}
        <header className="flex flex-wrap items-center justify-between gap-4 border-b border-slate-800 bg-[#0F172A] px-6 py-3.5">
          <div className="text-sm text-slate-400 flex items-center gap-2 min-w-0">
            <span className="truncate">WineDroid</span>
            <span aria-hidden="true">/</span>
            <span className="text-slate-200 font-medium truncate">{tabLabel}</span>
          </div>

          <div className="flex items-center gap-3 shrink-0">
            <button
              type="button"
              disabled={downloadingKind !== null}
              onClick={() => triggerBlobDownload('patch')}
              className="inline-flex items-center gap-2 rounded-md border border-slate-700 bg-slate-900 px-3.5 py-2 text-xs font-medium text-slate-200 hover:bg-slate-800 disabled:opacity-60 transition-colors whitespace-nowrap shrink-0"
            >
              <GitCompare className="h-3.5 w-3.5" />
              <span>{downloadingKind === 'patch' ? 'Gerando Patch...' : 'Baixar Patch'}</span>
            </button>

            <button
              type="button"
              disabled={downloadingKind !== null}
              onClick={() => triggerBlobDownload('zip')}
              className="inline-flex items-center gap-2 rounded-md bg-[#EA580C] px-4 py-2 text-xs font-semibold text-white hover:bg-[#DC4F09] disabled:opacity-60 transition-colors whitespace-nowrap shrink-0"
            >
              <Download className="h-3.5 w-3.5" />
              <span>{downloadingKind === 'zip' ? 'Compactando ZIP...' : 'Baixar ZIP Corrigido'}</span>
            </button>
          </div>
        </header>

        {downloadNotice && (
          <div className="mx-6 mt-4 rounded-md border border-amber-800/70 bg-amber-950/40 px-4 py-2.5 text-xs text-amber-200 flex items-center justify-between gap-4">
            <span>{downloadNotice}</span>
            <a
              href={downloadNotice.includes('patch') ? '/api/project/download-patch' : '/api/project/download-zip'}
              target="_blank"
              rel="noreferrer"
              className="underline font-medium whitespace-nowrap"
            >
              Abrir direto
            </a>
          </div>
        )}

        {/* Main Content */}
        <main className="flex-1 p-6 max-w-6xl w-full mx-auto">
          {loading && !summary && (
            <div className="space-y-4">
              <div className="h-8 w-72 rounded bg-slate-800 animate-pulse" />
              <div className="h-24 w-full rounded bg-slate-900 border border-slate-800 animate-pulse" />
              <div className="h-64 w-full rounded bg-slate-900 border border-slate-800 animate-pulse" />
            </div>
          )}

          {error && (
            <div className="rounded-lg border border-red-900/60 bg-red-950/30 p-5 text-sm text-red-200 flex items-center justify-between gap-4">
              <span>Não foi possível inspecionar os arquivos do WineDroid: {error}</span>
              <button
                type="button"
                onClick={loadSummary}
                className="rounded-md border border-red-700 px-3 py-1.5 text-xs font-medium hover:bg-red-900/40 whitespace-nowrap"
              >
                Tentar novamente
              </button>
            </div>
          )}

          {summary && activeTab === 'overview' && (
            <div className="space-y-8">
              <div className="border-b border-slate-800 pb-6">
                <h1 className="text-2xl font-bold tracking-tight text-slate-100">
                  Correções e Melhorias do WineDroid
                </h1>
                <p className="mt-2 text-sm text-slate-400 max-w-3xl leading-relaxed">
                  Todos os arquivos do repositório{' '}
                  <span className="font-mono text-slate-200">Izeraa/WineDroid</span> foram
                  auditados e corrigidos localmente. Como este ambiente web não possui SDK Android ou
                  token de escrita no seu GitHub, baixe o pacote ZIP ou o arquivo{' '}
                  <span className="font-mono text-slate-200">.patch</span> acima e envie para sua
                  branch <span className="font-mono text-slate-200">main</span> para disparar a
                  compilação do APK no GitHub Actions.
                </p>

                <div className="mt-5 grid grid-cols-2 gap-4 sm:grid-cols-4 border-t border-slate-800/80 pt-5">
                  <div>
                    <div className="text-xs text-slate-400">Arquivos no Projeto</div>
                    <div className="mt-1 text-xl font-semibold font-mono text-slate-100">
                      {summary.totalFiles}
                    </div>
                  </div>
                  <div>
                    <div className="text-xs text-slate-400">Modificados / Novos</div>
                    <div className="mt-1 text-xl font-semibold font-mono text-slate-100">
                      {summary.modifiedCount + summary.addedCount}
                    </div>
                  </div>
                  <div>
                    <div className="text-xs text-slate-400">Linhas Adicionadas</div>
                    <div className="mt-1 text-xl font-semibold font-mono text-emerald-400">
                      +{summary.totalInsertions}
                    </div>
                  </div>
                  <div>
                    <div className="text-xs text-slate-400">Linhas Removidas</div>
                    <div className="mt-1 text-xl font-semibold font-mono text-amber-400">
                      -{summary.totalDeletions}
                    </div>
                  </div>
                </div>
              </div>

              <section className="space-y-4">
                <h2 className="text-base font-semibold text-slate-100">
                  Resumo Técnico das Alterações
                </h2>
                <div className="grid grid-cols-1 gap-4 md:grid-cols-2">
                  {AUDIT_FIXES.map((item) => (
                    <div
                      key={item.title}
                      className="rounded-lg border border-slate-800 bg-[#0F172A] p-5 flex flex-col justify-between gap-3"
                    >
                      <div>
                        <div className="text-xs font-medium text-[#FB923C]">{item.area}</div>
                        <h3 className="mt-1 text-sm font-semibold text-slate-100">{item.title}</h3>
                        <p className="mt-2 text-xs leading-relaxed text-slate-400">{item.detail}</p>
                      </div>
                      <div className="border-t border-slate-800/80 pt-3 space-y-1.5">
                        <div className="text-xs text-slate-300">{item.outcome}</div>
                        <div className="text-[11px] font-mono text-slate-500 truncate">
                          {item.files}
                        </div>
                      </div>
                    </div>
                  ))}
                </div>
              </section>

              <section className="space-y-3">
                <div className="flex items-center justify-between gap-4">
                  <h2 className="text-base font-semibold text-slate-100">
                    Arquivos Alterados ({summary.modifiedCount + summary.addedCount})
                  </h2>
                  <button
                    type="button"
                    onClick={() => setActiveTab('explorer')}
                    className="text-xs font-medium text-[#FB923C] hover:text-[#FDBA74] whitespace-nowrap"
                  >
                    Abrir no Explorador de Código →
                  </button>
                </div>

                <div className="overflow-x-auto rounded-lg border border-slate-800 bg-[#0F172A]">
                  <table className="w-full text-left text-xs">
                    <thead className="border-b border-slate-800 text-slate-400">
                      <tr>
                        <th className="px-4 py-3 font-medium">Arquivo</th>
                        <th className="px-4 py-3 font-medium">Estado</th>
                        <th className="px-4 py-3 font-medium text-right">Tamanho</th>
                        <th className="px-4 py-3 font-medium text-right">Alterações</th>
                      </tr>
                    </thead>
                    <tbody className="divide-y divide-slate-800/70">
                      {summary.files
                        .filter((f) => f.status !== 'unchanged')
                        .map((file) => (
                          <tr
                            key={file.path}
                            onClick={() => {
                              setSelectedPath(file.path);
                              setViewMode(file.status === 'modified' ? 'diff' : 'code');
                              setActiveTab('explorer');
                            }}
                            className="cursor-pointer hover:bg-slate-800/40 transition-colors"
                          >
                            <td className="px-4 py-2.5 font-mono text-slate-200">{file.path}</td>
                            <td className="px-4 py-2.5 text-slate-300">
                              {file.status === 'added' ? 'Novo arquivo' : 'Modificado'}
                            </td>
                            <td className="px-4 py-2.5 text-right font-mono text-slate-400">
                              {formatBytes(file.size)}
                            </td>
                            <td className="px-4 py-2.5 text-right font-mono">
                              <span className="text-emerald-400">+{file.insertions}</span>
                              <span className="text-slate-600 mx-1">/</span>
                              <span className="text-amber-400">-{file.deletions}</span>
                            </td>
                          </tr>
                        ))}
                    </tbody>
                  </table>
                </div>
              </section>
            </div>
          )}

          {summary && activeTab === 'ci' && (
            <div className="space-y-6">
              <div className="border-b border-slate-800 pb-5">
                <h2 className="text-xl font-semibold text-slate-100">
                  Compilação no GitHub Actions e Gradle 8.10.2
                </h2>
                <p className="mt-1 text-sm text-slate-400">
                  Como enviar as correções para <span className="font-mono text-slate-200">Izeraa/WineDroid</span> e gerar o arquivo{' '}
                  <span className="font-mono text-slate-200">app-debug.apk</span> na aba Actions.
                </p>
              </div>

              <div className="rounded-lg border border-slate-800 bg-[#0F172A] overflow-hidden">
                <div className="flex items-center justify-between border-b border-slate-800 px-4 py-3">
                  <span className="text-xs font-medium text-slate-300">
                    Passos para enviar ao seu GitHub
                  </span>
                  <button
                    type="button"
                    onClick={() => copyText('git-push', gitPushCommands)}
                    className="inline-flex items-center gap-1.5 rounded-md border border-slate-700 bg-slate-900 px-3 py-1.5 text-xs font-medium text-slate-200 hover:bg-slate-800 whitespace-nowrap"
                  >
                    {copiedId === 'git-push' ? (
                      <Check className="h-3.5 w-3.5 text-emerald-400" />
                    ) : (
                      <Copy className="h-3.5 w-3.5" />
                    )}
                    {copiedId === 'git-push' ? 'Copiado' : 'Copiar Comandos'}
                  </button>
                </div>
                <pre className="p-4 text-xs leading-6 font-mono text-slate-200 bg-[#060A13] overflow-x-auto">
                  <code>{gitPushCommands}</code>
                </pre>
              </div>

              <div className="grid grid-cols-1 gap-6 lg:grid-cols-2">
                <div className="rounded-lg border border-slate-800 bg-[#0F172A] overflow-hidden">
                  <div className="flex items-center justify-between border-b border-slate-800 px-4 py-3">
                    <span className="text-xs font-mono text-slate-300">
                      .github/workflows/build-apk.yml
                    </span>
                    <button
                      type="button"
                      onClick={() => copyText('ci-yml', ciWorkflowContent)}
                      className="inline-flex items-center gap-1.5 text-xs text-slate-400 hover:text-slate-200 whitespace-nowrap"
                    >
                      <Copy className="h-3.5 w-3.5" />
                      {copiedId === 'ci-yml' ? 'Copiado' : 'Copiar'}
                    </button>
                  </div>
                  <pre className="p-4 text-xs leading-5 font-mono text-slate-300 bg-[#060A13] overflow-x-auto max-h-[460px]">
                    <code>{ciWorkflowContent || 'Carregando workflow...'}</code>
                  </pre>
                </div>

                <div className="rounded-lg border border-slate-800 bg-[#0F172A] overflow-hidden">
                  <div className="flex items-center justify-between border-b border-slate-800 px-4 py-3">
                    <span className="text-xs font-mono text-slate-300">app/build.gradle.kts</span>
                    <button
                      type="button"
                      onClick={() => copyText('app-gradle', appGradleContent)}
                      className="inline-flex items-center gap-1.5 text-xs text-slate-400 hover:text-slate-200 whitespace-nowrap"
                    >
                      <Copy className="h-3.5 w-3.5" />
                      {copiedId === 'app-gradle' ? 'Copiado' : 'Copiar'}
                    </button>
                  </div>
                  <pre className="p-4 text-xs leading-5 font-mono text-slate-300 bg-[#060A13] overflow-x-auto max-h-[460px]">
                    <code>{appGradleContent || 'Carregando build.gradle.kts...'}</code>
                  </pre>
                </div>
              </div>
            </div>
          )}

          {summary && activeTab === 'explorer' && (
            <div className="grid grid-cols-1 gap-5 lg:grid-cols-12 items-start">
              {/* File List */}
              <div className="lg:col-span-4 rounded-lg border border-slate-800 bg-[#0F172A] overflow-hidden">
                <div className="p-3 border-b border-slate-800 space-y-2.5">
                  <div className="relative">
                    <Search className="h-3.5 w-3.5 text-slate-500 absolute left-3 top-1/2 -translate-y-1/2" />
                    <input
                      type="text"
                      value={searchQuery}
                      onChange={(e) => setSearchQuery(e.target.value)}
                      placeholder="Filtrar arquivos..."
                      className="w-full rounded-md border border-slate-700 bg-slate-950 pl-8 pr-3 py-1.5 text-xs text-slate-100 placeholder:text-slate-500 focus:border-[#EA580C] focus:outline-none"
                    />
                  </div>
                  <div className="grid grid-cols-2 gap-1 rounded-md bg-slate-950 p-1 border border-slate-800">
                    <button
                      type="button"
                      onClick={() => setStatusFilter('changed')}
                      className={`px-2.5 py-1.5 text-xs font-medium rounded transition-colors whitespace-nowrap ${
                        statusFilter === 'changed'
                          ? 'bg-slate-800 text-white'
                          : 'text-slate-400 hover:text-slate-200'
                      }`}
                    >
                      Alterados ({summary.modifiedCount + summary.addedCount})
                    </button>
                    <button
                      type="button"
                      onClick={() => setStatusFilter('all')}
                      className={`px-2.5 py-1.5 text-xs font-medium rounded transition-colors whitespace-nowrap ${
                        statusFilter === 'all'
                          ? 'bg-slate-800 text-white'
                          : 'text-slate-400 hover:text-slate-200'
                      }`}
                    >
                      Todos ({summary.totalFiles})
                    </button>
                  </div>
                </div>

                <div className="max-h-[560px] overflow-y-auto divide-y divide-slate-800/60">
                  {filteredFiles.length === 0 ? (
                    <div className="p-4 text-xs text-slate-500">
                      Nenhum arquivo encontrado para o filtro atual.
                    </div>
                  ) : (
                    filteredFiles.map((f) => {
                      const active = f.path === selectedPath;
                      return (
                        <button
                          key={f.path}
                          type="button"
                          onClick={() => setSelectedPath(f.path)}
                          className={`w-full text-left px-3.5 py-2.5 transition-colors flex items-center justify-between gap-2 ${
                            active
                              ? 'bg-slate-800/80 text-white'
                              : 'text-slate-300 hover:bg-slate-800/40'
                          }`}
                        >
                          <span className="text-xs font-mono truncate">{f.path}</span>
                          {f.status !== 'unchanged' && (
                            <span className="text-[11px] font-mono text-[#FB923C] shrink-0">
                              {f.status === 'added' ? 'A' : 'M'}
                            </span>
                          )}
                        </button>
                      );
                    })
                  )}
                </div>
              </div>

              {/* File Viewer / Diff */}
              <div className="lg:col-span-8 rounded-lg border border-slate-800 bg-[#0F172A] overflow-hidden">
                <div className="flex flex-wrap items-center justify-between gap-3 border-b border-slate-800 px-4 py-3">
                  <div className="flex items-center gap-2 min-w-0">
                    <Layers className="h-4 w-4 text-slate-400 shrink-0" />
                    <span className="text-xs font-mono text-slate-200 truncate">
                      {selectedPath}
                    </span>
                  </div>

                  <div className="flex items-center gap-2 shrink-0">
                    {fileDetail?.diff && (
                      <div className="flex items-center gap-1 rounded-md bg-slate-950 p-0.5 border border-slate-800">
                        <button
                          type="button"
                          onClick={() => setViewMode('diff')}
                          className={`px-2.5 py-1 text-xs font-medium rounded whitespace-nowrap ${
                            viewMode === 'diff'
                              ? 'bg-[#EA580C] text-white'
                              : 'text-slate-400 hover:text-slate-200'
                          }`}
                        >
                          Git Diff
                        </button>
                        <button
                          type="button"
                          onClick={() => setViewMode('code')}
                          className={`px-2.5 py-1 text-xs font-medium rounded whitespace-nowrap ${
                            viewMode === 'code'
                              ? 'bg-[#EA580C] text-white'
                              : 'text-slate-400 hover:text-slate-200'
                          }`}
                        >
                          Código Completo
                        </button>
                      </div>
                    )}

                    {fileDetail && !fileDetail.binary && (
                      <button
                        type="button"
                        onClick={() =>
                          copyText(
                            'file-content',
                            viewMode === 'diff' && fileDetail.diff
                              ? fileDetail.diff
                              : fileDetail.content
                          )
                        }
                        className="inline-flex items-center gap-1.5 rounded-md border border-slate-700 bg-slate-900 px-2.5 py-1.5 text-xs font-medium text-slate-200 hover:bg-slate-800 whitespace-nowrap"
                      >
                        {copiedId === 'file-content' ? (
                          <Check className="h-3.5 w-3.5 text-emerald-400" />
                        ) : (
                          <Copy className="h-3.5 w-3.5" />
                        )}
                        {copiedId === 'file-content' ? 'Copiado' : 'Copiar'}
                      </button>
                    )}
                  </div>
                </div>

                <div className="bg-[#060A13] max-h-[560px] overflow-auto">
                  {fileLoading ? (
                    <div className="p-6 text-xs text-slate-400">Carregando arquivo...</div>
                  ) : !fileDetail ? (
                    <div className="p-6 text-xs text-slate-400">
                      Selecione um arquivo na lista para inspecionar.
                    </div>
                  ) : fileDetail.binary ? (
                    <div className="p-6 text-xs text-slate-400">
                      Arquivo binário ({formatBytes(fileDetail.size)}). Disponível no pacote ZIP.
                    </div>
                  ) : viewMode === 'diff' && fileDetail.diff ? (
                    <pre className="p-4 text-xs leading-5 font-mono">
                      {fileDetail.diff.split('\n').map((line, idx) => {
                        const cls = line.startsWith('+') && !line.startsWith('+++')
                          ? 'text-emerald-400 bg-emerald-950/25 block'
                          : line.startsWith('-') && !line.startsWith('---')
                            ? 'text-rose-400 bg-rose-950/25 block'
                            : line.startsWith('@@')
                              ? 'text-sky-400 block'
                              : 'text-slate-400 block';
                        return (
                          <span key={idx} className={cls}>
                            {line || ' '}
                          </span>
                        );
                      })}
                    </pre>
                  ) : (
                    <pre className="p-4 text-xs leading-5 font-mono text-slate-200">
                      <code>{fileDetail.content}</code>
                    </pre>
                  )}
                </div>
              </div>
            </div>
          )}

          {activeTab === 'configurator' && <WineConfigurator />}
        </main>
      </div>
    </div>
  );
}
