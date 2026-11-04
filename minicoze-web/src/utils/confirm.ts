import { HookAPI } from "antd/es/modal/useModal";

let modalApi: HookAPI | null = null;

/**
 * 统一的删除确认弹窗
 * @param onConfirm 点击确认后的回调函数（比如调删除接口）
 * @param title 标题（默认：确认删除？）
 * @param content 描述（默认：删除后不可恢复，确定要继续吗？）
 */
export const setModalApi = ( api : HookAPI | null ) => {
    modalApi = api;
}

/**
 * 兜底确认：Modal 实例没初始化时用浏览器原生 confirm。
 * 🔴 为什么要兜底：旧实现只 console.error 后直接 return —— 用户点了「删除」
 *    什么都没发生（没有弹窗、没有请求），看起来像「删除按钮坏了」。
 *    现在至少能确认一次并真正执行删除。
 */
const fallbackConfirm = (
    onConfirm:() => void | Promise<void>,
    title: string,
    content: string,
) => {
    console.error("Modal实例未初始化，已回退到浏览器原生确认框（请在 AppLayout 中调用 setModalApi）");
    if (typeof window === 'undefined' || !window.confirm(`${title}\n\n${content}`)) {
        return;
    }
    try {
        const r = onConfirm();
        if (r && typeof (r as Promise<void>).catch === 'function') {
            (r as Promise<void>).catch((err) => console.error('删除操作失败', err));
        }
    } catch (err) {
        console.error('删除操作失败', err);
    }
}

export const ConfirmDelete = (
    onConfirm:() => void | Promise<void>,
    title='确认删除？',
    content='删除后不可恢复，确定要继续吗？'
) =>{
    if(!modalApi){
        fallbackConfirm(onConfirm, title, content);
        return;
    }

    modalApi.confirm({
        title,
        content,
        okText:'确认删除',
        okType:'danger',
        cancelText:'取消',
        onOk:async () => {
            await onConfirm();
        },
    })
}
