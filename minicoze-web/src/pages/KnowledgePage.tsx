// 第一步：先把骨架搭出来
import { Button, Row, Col,Typography } from 'antd';
import { DatabaseOutlined, PlusOutlined } from '@ant-design/icons';
import HoverCard from '@/components/cssComponents/HoverCard';
// import EmptyState from '@/components/status/EmptyState'; // 用你封装的组件

function KnowledgePage() {
  const {Title,Text} = Typography;
  
  return (
    <div>
      {/* 1. 顶部标题和操作区 */}
      <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', marginBottom: 24 }}>
        <Title level={2} style={{ margin: 0 }}>我的知识库</Title>
        <Button type="primary" size="large" icon={<PlusOutlined />}>新建知识库</Button>
      </div>

      {/* 2. 知识库卡片列表区 */}
      <Row gutter={[24, 24]}>
        {/* 这里以后用 map 循环渲染真实数据 */}
        <Col span={8}>
          <HoverCard bodyStyle={{padding:'0'}} style={{height:'auto',width:'100%'}}>
              <div style={{ padding: '20px',textAlign:'left' }}>
              {/* 自定义头部 */}
              <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', marginBottom: 13 }}>
                
                <div style={{ display: 'flex', alignItems: 'center', gap: 8 }}>
                  <DatabaseOutlined style={{ color: '#ed9ac6', fontSize: 20 }} />
                  <Text strong style={{ fontSize: 16 }}>产品手册库</Text>
                </div>
                <Text type="secondary" style={{ fontSize: 13 }}>3 个文档</Text>
              </div>
              
              {/* 描述内容 */}
              <Text 
                type="secondary" 
                style={{ 
                display: '-webkit-box',
                WebkitLineClamp: 2, 
                WebkitBoxOrient: 'vertical', 
                overflow: 'hidden', 
                }}
              >
                关于产品的所有常见问题，包括使用方法、售后政策等
              </Text>


              

            </div>
          </HoverCard>
        </Col>
      </Row>

      {/* 3. 空态兜底（先用你封装的组件测试一下） */}
      {/* <EmptyState type="list" action={<Button>新建</Button>} /> */}
    </div>
  );
}

export default KnowledgePage;