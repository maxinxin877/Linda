import { HookAPI } from "antd/es/modal/useModal";

let modalApi: HookAPI | null = null;

/**
 * 统一的删除确认弹窗
 * @param onConfirm 点击确认后的回调函数（比如调删除接口）
 * @param title 标题（默认：确认删除？）
 * @param content 描述（默认：删除后不可恢复，确定要继续吗？）
 */
export const setModalApi = ( api : HookAPI ) => {
    modalApi = api;
}

export const ConfirmDelete = (
    onConfirm:() => void | Promise<void>,
    title='确认删除？',
    content='删除后不可恢复，确认要继续吗？'
) =>{
    if(!modalApi){
        console.error("Modal实例未初始化，请在 AppLayout 中调用 setModalApi");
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