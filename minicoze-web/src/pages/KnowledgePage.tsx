// 第一步：先把骨架搭出来
import { Button, Row, Col,Typography, Tag, Modal, Form, Input } from 'antd';
import { DatabaseOutlined, PlusOutlined } from '@ant-design/icons';
import HoverCard from '@/components/cssComponents/HoverCard';
import { useEffect, useState } from 'react';
import { http } from '@/utils/request';
import LoadingState from '@/components/status/LoadingState';
import EmptyState from '@/components/status/EmptyState';
import { Link } from 'react-router-dom';
// import EmptyState from '@/components/status/EmptyState'; // 用你封装的组件


interface KnowledgeBaseItems {
  kbId:string,
  name:string,
  description:string,
  documentCount:number,
  status:string,
  decumentCount:number
}



function KnowledgePage() {

  const {Title,Text} = Typography;
  const [isModalOpen,setIsModalOpen] = useState(false);
  
  const [data,setData] = useState<KnowledgeBaseItems[]>([]);
  const [loading,setLoading] = useState(true);

  useEffect(() => {
    const fetchList = async () => {
      try{
        setLoading(true);

        const res = await http.get<{list:KnowledgeBaseItems[],total:number}>(
          '/knowledge-bases',
          {params:{page:1,pageSize:20}}
        );

        setData(res?.list || []);
      } catch(error){
        console.error("获取列表失败",error);
      } finally{
        setLoading(false);
      }
    }

    fetchList();
  },[])

  return (
    <div>
      {/* 1. 顶部标题和操作区 */}
      <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', marginBottom: 24 }}>
        <Title level={2} style={{ margin: 0 }}>我的知识库</Title>
        <Button 
          type="primary" 
          size="large" 
          icon={<PlusOutlined />} 
          onClick={()=>setIsModalOpen(true)}
        >
            新建知识库
        </Button>
      </div>

      {
        loading ? (
          <LoadingState mode='page'/> 
        ) : data.length === 0 ? (
        <EmptyState 
          type='list' 
          action={ <Button type='primary' icon={<PlusOutlined/>} onClick={()=>setIsModalOpen(true)}>新建第一个知识库</Button> }
          />) : (
            <Row gutter={[24,24]}>
              {
                data.map((item) => (
                  <Col xs={24} sm={12} lg={8} xl={6} key={item.kbId}>
                    <Link to={`/app/knowlegde/${item.kbId}`}>
                      <HoverCard 
                        bodyStyle={{padding:'0',justifyContent:'flex-start'}}
                        style={{height:'auto',width:'100%'}}
                      >
                        <div style={{padding:'20px',textAlign:'left'}}>

                          <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', marginBottom: 12 }}>
                            <div style={{ display: 'flex', alignItems: 'center', gap: 8 }}>
                               <DatabaseOutlined style={{ color: '#ed9ac6', fontSize: 20 }} />
                               <Text strong style={{ fontSize: 16 }}>{item.name}</Text>
                            </div>

                             <Tag color="default">{item.documentCount || 0} 个文档</Tag>
                          </div>

                          <Text 
                            type="secondary" 
                            style={{ 
                              display: '-webkit-box', 
                              WebkitLineClamp: 2, 
                              WebkitBoxOrient: 'vertical', 
                              overflow: 'hidden',
                              fontSize: 13,
                            }}
                          >
                            {item.description || '暂无描述'}
                          </Text>
                        </div>
                      </HoverCard>
                    </Link>
                  </Col>
                ))
              }
            </Row>
          )
      }

      <Modal
        title="新建知识库"
        open={isModalOpen}
        onOk={() => {
          // 这里明天写：提交表单、调 POST 接口
          setIsModalOpen(false); // 暂时先写个关闭
        }}
        onCancel={() => setIsModalOpen(false)}
        okText="确认创建"
        cancelText="取消"
        width={520}
      >
        <Form layout="vertical" style={{ marginTop: 24 }}>
          <Form.Item 
            label="知识库名称" 
            name="name" 
            rules={[{ required: true, message: '请输入知识库名称' }]}
          >
            <Input placeholder="请输入知识库名称" maxLength={64} />
          </Form.Item>
          <Form.Item label="知识库描述" name="description">
            <Input.TextArea 
              placeholder="请输入知识库描述（可选）" 
              rows={3} 
              maxLength={200} 
            />
          </Form.Item>
          {/* 注意：接口文档里写创建必须要 embeddingModelId，明天我们再加下拉框 */}
        </Form>
      </Modal>
           
    </div>
  );
}

export default KnowledgePage;