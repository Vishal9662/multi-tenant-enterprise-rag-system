import { Routes } from '@angular/router';
import { WorkspaceHome } from './workspace-home';
import { WorkspaceOverview } from './workspace-overview';
import { DocumentLibrary } from './document-library';
import { AdminInvite } from './admin-invite';

export const routes: Routes = [
  {
    path: '',
    component: WorkspaceHome,
    children: [
      { path: '', pathMatch: 'full', redirectTo: 'overview' },
      { path: 'overview', component: WorkspaceOverview },
      { path: 'documents', component: DocumentLibrary },
      { path: 'admin/invite', component: AdminInvite },
      { path: '**', redirectTo: 'overview' },
    ],
  },
];
