// 该文件是 UI 框架预留的「模型配置」落点（原为「待开发」占位）。
// 页面实现位于 pages/models/，此处仅挂载，不修改菜单与面包屑。
// 路由：/app/modal-config
//
// 说明：模型管理的主入口是 /app/models（侧栏「模型管理」），本路由作为同一页面的
// 兼容入口保留 —— 原「待开发」占位会让这个 URL 指向一个空页。
import ModelsPage from './models/ModelsPage';

function ModalConfigPage() {
  return <ModelsPage />;
}

export default ModalConfigPage;
