import LoadingState from './status/LoadingState';

/** 页面级加载占位，供路由懒加载 Suspense 使用 */
export default function PageLoading() {
  return <LoadingState mode="page" tip="加载中..." />;
}
