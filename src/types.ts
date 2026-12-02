export interface ProjectFileEntry {
  path: string;
  size: number;
  binary: boolean;
  status: 'modified' | 'added' | 'unchanged';
  insertions: number;
  deletions: number;
}

export interface ProjectSummary {
  repoUrl: string;
  branch: string;
  commitHash: string;
  totalFiles: number;
  modifiedCount: number;
  addedCount: number;
  totalInsertions: number;
  totalDeletions: number;
  files: ProjectFileEntry[];
}

export interface ProjectFileDetail {
  path: string;
  size: number;
  binary: boolean;
  content: string;
  diff: string;
}

export type WorkspaceTab = 'overview' | 'ci' | 'explorer' | 'configurator';
