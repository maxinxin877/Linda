import { Button, Result } from "antd";
import { Component, ErrorInfo, ReactNode } from "react";
import { useRouteError, isRouteErrorResponse  } from "react-router-dom";

interface Props {
    children:ReactNode;
}

interface State {
    hasError:boolean;
    error?:Error;
}

// 1.普通组件渲染错误的错误边界
class ErrorBoundaryCore extends Component<Props,State> {
    state:State = {
        hasError:false,
    };

    static getDerivedStateFromError(error:Error):State {
        return {hasError:true,error}
    }

    componentDidCatch(error: Error, errorInfo: ErrorInfo) {
        console.error("ErrorBoundary 捕获到前端错误：",error,errorInfo);
    }

    handleReset = ()=>{
        this.setState({hasError:false,error:undefined});
        window.location.reload();
    }

    render(){
        if(this.state.hasError){
            return(
                <Result
                    status={'error'}
                    title='页面出错了'
                    subTitle={this.state.error?.message || '前端代码运行异常，请刷新页面重试'}
                    extra={
                        <Button type="primary" onClick={this.handleReset}>
                            刷新页面
                        </Button>
                    }
                    style={{paddingTop:'15vh'}}
                />
            )
        }

        return this.props.children;
    }
}

// 2.React Router 渲染错误的错误边界
export default function ErrorBoundary({ children }: Props) {
  // 从 React Router 获取错误
   const  routeError = useRouteError();

  // 如果是 React Router 拦截到的错误，直接渲染 Result
  if (routeError) {
    let errorMsg = '发生未知错误';
    if (isRouteErrorResponse(routeError)) {
      errorMsg = routeError.statusText || `请求错误 ${routeError.status}`;
    } else if (routeError instanceof Error) {
      errorMsg = routeError.message;
    }

    return (
      <Result
        status="error"
        title="页面出错了"
        subTitle={errorMsg}
        extra={
          <Button type="primary" onClick={() => window.location.reload()}>
            刷新页面
          </Button>
        }
        style={{ paddingTop: '15vh' }}
      />
    );
  }

  // 否则，使用我们自己写的类组件兜底
  return <ErrorBoundaryCore>{children}</ErrorBoundaryCore>;
}


