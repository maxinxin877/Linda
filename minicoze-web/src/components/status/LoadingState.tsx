import { Skeleton, Spin } from "antd";


type LoadingMode = 'page' | 'card' | 'inline';

interface LoadingStateProps  {
  mode?:LoadingMode;
  tip?:string;
  rows?:number;
}


function LoadingState({
  mode = 'page',
  tip = '加载中...',
  rows = 4,
}:LoadingStateProps){
  // 1. 页面加载
  if(mode === 'page'){
    return (
      <div style={{padding:'24px'}}>
        <Skeleton active paragraph={{ rows }}/>
      </div>
    )
  }

  // 2. 卡片加载
  if(mode === 'card'){
    return (
      <div style={{padding:'16px'}}>
        <Skeleton active paragraph={{ rows : 2 }}/>
      </div>
    )
  }  

  // 3. 内联加载
  if(mode === 'inline'){
    return (
      <div style={{padding:'16px'}}>
        <Spin tip={tip}>
          <div style={{height:'40px'}}/>
        </Spin>
      </div>
    )
  }  
}

export default LoadingState;