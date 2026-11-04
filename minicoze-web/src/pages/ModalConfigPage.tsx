// 该文件是 UI 框架预留的「模型配置」落点（原为「待开发」占位）。
// 页面实现位于 pages/models/，此处仅挂载，不修改路由、菜单与面包屑。
// 路由：/app/modal-config（router/index.tsx 保持不变）
import ModelsPage from './models/ModelsPage';

function ModalConfigPage() {
  return <ModelsPage />;
}

export default ModalConfigPage;