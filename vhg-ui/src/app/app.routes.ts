import { Routes } from '@angular/router';
import { WorkspaceHome } from './components/workspace-home-component/workspace-home.component';
import { WorkspaceOverview } from './components/workspace-overview-component/workspace-overview.component';
import { DocumentLibrary } from './components/document-library-component/document-library.component';
import { AdminMembers } from './components/admin-members-component/admin-members.component';
import { AdminTenants } from './components/admin-tenant-component/admin-tenants.component';
import { Chat } from './components/chat-component/chat.component';

export const routes: Routes = [
  {
    path: '',
    component: WorkspaceHome,
    children: [
      { path: '', pathMatch: 'full', redirectTo: 'overview' },
      { path: 'overview', component: WorkspaceOverview },
      { path: 'documents', component: DocumentLibrary },
      { path: 'chat', component: Chat },
      { path: 'admin/members', component: AdminMembers },
      { path: 'admin/tenants', component: AdminTenants },
      { path: '**', redirectTo: 'overview' },
    ],
  },
];
