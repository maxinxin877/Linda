// minicoze-web/src/pages/agentEval/DatasetDetailPage.tsx
import { useCallback, useEffect, useState } from 'react';
import { useNavigate, useParams } from 'react-router-dom';
import { Button, Space, Table, Typography } from 'antd';
import type { ColumnsType } from 'antd/es/table';
import { ArrowLeftOutlined, PlusOutlined, ReloadOutlined } from '@ant-design/icons';
import { deleteDatasetItem, getDataset } from '../../api/agentEval';
import type { DatasetDetailVO, DatasetItemVO } from '../../types/agentEval';
import { EmptyState, ErrorState, LoadingState } from '../../components/status';
import { confirmDelete } from '../../components/status/confirmDelete';
import { errorTypeOf } from '../../utils/errorType';
import { formatDateTime } from '../../utils/formatDateTime';
import ItemBatchAddModal from '../../components/agentEval/ItemBatchAddModal';

const { Title, Text, Paragraph } = Typography;

const ITEM_PAGE_SIZE = 100;

/**
 * 评测集详情：管理这条集下的测试数据条目。
 *
 * 后端 GET /datasets/{id} 的条目是分页的（itemTotal 才是总数、items 只是当前页），
 * 所以这里用 page state 驱动 load，而不是把 items.length 当总数。
 */
export default function DatasetDetailPage() {
  const navigate = useNavigate();
  const { datasetId = '' } = useParams<{ datasetId: string }>();

  const [detail, setDetail] = useState<DatasetDetailVO | null>(null);
  const [page, setPage] = useState(1);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<unknown>(null);
  const [addOpen, setAddOpen] = useState(false);
  const [reloadKey, setReloadKey] = useState(0);

  const load = useCallback(async () => {
    if (!datasetId) {
      setLoading(false);
      return;
    }
    setLoading(true);
    try {
      const data = await getDataset(datasetId, { itemPage: page, itemPageSize: ITEM_PAGE_SIZE }, { silent: true });
      setDetail(data);
      setError(null);
    } catch (requestError: unknown) {
      setError(requestError);
    } finally {
      setLoading(false);
    }
  }, [datasetId, page, reloadKey]);

  useEffect(() => {
    void load();
  }, [load]);

  const remove = (item: DatasetItemVO) =>
    confirmDelete({
      title: '删除这条数据？',
      content: '删除后不可恢复。已经跑过的实验读的是当时快照，报告不受影响。',
      onOk: async () => {
        await deleteDatasetItem(datasetId, item.id);
        void load();
      }
    });

  const columns: ColumnsType<DatasetItemVO> = [
    {
      title: '#',
      key: 'index',
      width: 60,
      align: 'right',
      render: (_, __, index) => (page - 1) * ITEM_PAGE_SIZE + index + 1
    },
    {
      title: '输入',
      dataIndex: 'input',
      render: (value: string) => <Paragraph style={{ margin: 0, whiteSpace: 'pre-wrap' }}>{value}</Paragraph>
    },
    {
      title: '预期输出',
      dataIndex: 'expectedOutput',
      render: (value: string | null) => (value ? <Text style={{ whiteSpace: 'pre-wrap' }}>{value}</Text> : <Text type="secondary">—</Text>)
    },
    {
      title: '备注',
      dataIndex: 'remark',
      width: 140,
      render: (value: string | null) => (value ? <Text type="secondary">{value}</Text> : '—')
    },
    {
      title: '创建时间',
      dataIndex: 'createdAt',
      width: 150,
      render: (value: string) => formatDateTime(value)
    },
    {
      title: '操作',
      key: 'actions',
      width: 90,
      render: (_, record) => (
        <Button size="small" danger onClick={() => remove(record)}>
          删除
        </Button>
      )
    }
  ];

  const header = (
    <div style={{ display: 'flex', alignItems: 'flex-start', justifyContent: 'space-between', gap: 12, flexWrap: 'wrap', marginBottom: 16 }}>
      <Space direction="vertical" size={2}>
        <Space size={8} align="center">
          <Button size="small" icon={<ArrowLeftOutlined />} onClick={() => navigate('/app/eval?tab=datasets')}>
            返回
          </Button>
          <Title level={4} style={{ margin: 0 }}>
            {detail?.name ?? '评测集'}
          </Title>
        </Space>
        {detail?.description && (
          <Text type="secondary" style={{ fontSize: 12 }}>
            {detail.description}
          </Text>
        )}
      </Space>
      <Space wrap>
        <Button icon={<ReloadOutlined />} onClick={() => setReloadKey((key) => key + 1)}>
          刷新
        </Button>
        <Button type="primary" icon={<PlusOutlined />} onClick={() => setAddOpen(true)}>
          批量加数据
        </Button>
      </Space>
    </div>
  );

  let content: React.ReactNode;
  if (!datasetId) {
    content = (
      <ErrorState
        type="notfound"
        title="缺少评测集参数"
        description="这个地址没有带数据集 id，请从评测管理列表点进某个评测集。"
        onRetry={() => navigate('/app/eval?tab=datasets')}
      />
    );
  } else if (loading) {
    content = <LoadingState mode="page" rows={6} />;
  } else if (error && !detail) {
    content = (
      <ErrorState
        type={errorTypeOf(error)}
        description="评测集加载失败，请确认后端服务已启动后重试"
        onRetry={() => setReloadKey((key) => key + 1)}
      />
    );
  } else {
    content = (
      <>
        <Text type="secondary" style={{ fontSize: 12 }}>
          共 {detail?.itemTotal ?? 0} 条数据
          {detail && detail.itemTotal > ITEM_PAGE_SIZE && '（分页显示，每页 100 条）'}
          {(detail?.itemTotal ?? 0) === 0 && ' —— 先加几条数据，才能发起评测实验'}
        </Text>
        <Table<DatasetItemVO>
          rowKey="id"
          size="middle"
          columns={columns}
          dataSource={detail?.items ?? []}
          style={{ marginTop: 12 }}
          locale={{
            emptyText: (
              <EmptyState
                type="list"
                title="还没有数据"
                description="一条数据 = 一次输入，可选配一个预期输出让评估器对照"
                action={<Button type="primary" icon={<PlusOutlined />} onClick={() => setAddOpen(true)}>批量加数据</Button>}
              />
            )
          }}
          pagination={
            (detail?.itemTotal ?? 0) > ITEM_PAGE_SIZE
              ? {
                  current: page,
                  pageSize: ITEM_PAGE_SIZE,
                  total: detail?.itemTotal ?? 0,
                  showTotal: (count) => `共 ${count} 条`,
                  onChange: (nextPage) => setPage(nextPage)
                }
              : false
          }
        />
      </>
    );
  }

  return (
    <div>
      {header}
      {content}
      <ItemBatchAddModal
        open={addOpen}
        datasetId={datasetId}
        onClose={() => setAddOpen(false)}
        onAdded={() => {
          setAddOpen(false);
          setPage(1);
          setReloadKey((key) => key + 1);
        }}
      />
    </div>
  );
}
