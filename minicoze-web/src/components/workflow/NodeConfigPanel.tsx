import { useEffect, useState } from "react";
import { useNavigate } from "react-router-dom";
import WorkflowOutputFields from "./WorkflowOutputFields";
import type {
  AssignNodeData,
  ConditionNodeData,
  HttpMethod,
  HttpNodeData,
  LoopNodeData,
  PluginNodeData,
  WorkflowNode as WorkflowNodeType,
  WorkflowNodeType as WorkflowNodeKind,
} from "../../types/workflow";
import { getModelConfigs, type ModelConfig } from "../../api/agents";
import { getPluginDetail, listPlugins } from "../../api/plugin";
import type { PluginDetailVO, PluginToolVO } from "../../types/plugin";

type NodeConfigPanelProps = {
  node: WorkflowNodeType;
  title: string;
  onUpdate: (nodeId: string, field: string, value: unknown) => void;
  onClose: () => void;
  onSelectNode?: (nodeId: string) => void;
  onCreateLoopBody?: (loopId: string, type: WorkflowNodeKind) => void;
  onRemoveLoopBody?: (loopId: string) => void;
  /** 当前 Loop 绑定的循环体节点（渲染用，来自完整 nodes） */
  loopBodyNode?: WorkflowNodeType | null;
};

const VARIABLE_REFERENCE_HINT =
  "引用其他节点的数据时，请使用 {{节点ID.字段名}} 格式。节点 ID 可在画布对应节点标题下方查看并复制。";

const HTTP_METHODS: HttpMethod[] = ["GET", "POST", "PUT", "PATCH", "DELETE"];

const LOOP_BODY_OPTIONS: Array<{ type: WorkflowNodeKind; label: string }> = [
  { type: "llm", label: "大模型" },
  { type: "knowledge", label: "知识库" },
  { type: "plugin", label: "插件" },
  { type: "http", label: "HTTP 请求" },
  { type: "assign", label: "变量赋值" },
];

const HTTP_TIMEOUT_DEFAULT = 20000;
const HTTP_TIMEOUT_MIN = 1000;
const HTTP_TIMEOUT_MAX = 30000;

/**
 * 超时输入框：本地保留用户正在输入的原始字符串。
 *
 * 直接受控于 number 时，清空会被 Number("")=0 立刻写回，输入框永远显示一个 "0"，
 * 后续输入变成 "0xxx"。这里只在能解析出数字时回写 data，空串先留在本地，
 * 失焦时再兜底成合法值，落库仍然是 number。
 */
function HttpTimeoutInput({
  value,
  onChange,
}: {
  value: number;
  onChange: (next: number) => void;
}) {
  const [draft, setDraft] = useState(String(value));

  useEffect(() => {
    setDraft(String(value));
  }, [value]);

  return (
    <input
      type="number"
      min={HTTP_TIMEOUT_MIN}
      max={HTTP_TIMEOUT_MAX}
      step={1000}
      value={draft}
      onChange={(event) => {
        const raw = event.target.value;
        setDraft(raw);
        if (raw.trim() === "") return;
        const next = Number(raw);
        if (Number.isFinite(next)) onChange(next);
      }}
      onBlur={() => {
        const next = Number(draft);
        const normalized =
          Number.isFinite(next) && next >= HTTP_TIMEOUT_MIN && next <= HTTP_TIMEOUT_MAX
            ? next
            : HTTP_TIMEOUT_DEFAULT;
        setDraft(String(normalized));
        onChange(normalized);
      }}
    />
  );
}

/**
 * 可用的对话模型列表。
 *
 * 只在面板第一次打开时拉一次，模块级缓存：节点配置面板会被反复挂载，
 * 每次都请求一遍纯属浪费，而模型配置在一次编辑过程中极少变化。
 */
let chatModelCache: ModelConfig[] | null = null;
let pluginToolCache: PluginToolOption[] | null = null;

type PluginToolOption = {
  plugin: PluginDetailVO;
  tool: PluginToolVO;
};

function useChatModels() {
  const [models, setModels] = useState<ModelConfig[]>(chatModelCache ?? []);
  const [loading, setLoading] = useState(chatModelCache === null);

  useEffect(() => {
    if (chatModelCache) return;
    let cancelled = false;
    getModelConfigs()
      .then((page) => {
        const chatOnly = (page.items ?? page.list ?? []).filter(
          (item) => item.modelType === "chat"
        );
        chatModelCache = chatOnly;
        if (!cancelled) setModels(chatOnly);
      })
      .catch(() => {
        if (!cancelled) setModels([]);
      })
      .finally(() => {
        if (!cancelled) setLoading(false);
      });
    return () => {
      cancelled = true;
    };
  }, []);

  return { models, loading };
}

async function loadPluginTools(): Promise<PluginToolOption[]> {
  if (pluginToolCache) return pluginToolCache;

  const list = await listPlugins();
  const activePlugins = (list.list ?? []).filter(
    (plugin) => plugin.status === "active",
  );
  const details = await Promise.all(
    activePlugins.map((plugin) => getPluginDetail(plugin.id)),
  );
  pluginToolCache = details.flatMap((plugin) =>
    (plugin.tools ?? [])
      .filter((tool) => tool.status === "active")
      .map((tool) => ({ plugin, tool })),
  );
  return pluginToolCache;
}

function usePluginTools() {
  const [tools, setTools] = useState<PluginToolOption[]>(pluginToolCache ?? []);
  const [loading, setLoading] = useState(pluginToolCache === null);
  const [error, setError] = useState("");
  const [reloadKey, setReloadKey] = useState(0);

  useEffect(() => {
    let active = true;
    if (reloadKey > 0) pluginToolCache = null;
    setLoading(true);
    setError("");

    loadPluginTools()
      .then((items) => {
        if (active) setTools(items);
      })
      .catch((requestError: unknown) => {
        if (active) {
          setTools([]);
          setError(
            requestError instanceof Error
              ? requestError.message
              : "插件工具加载失败",
          );
        }
      })
      .finally(() => {
        if (active) setLoading(false);
      });

    return () => {
      active = false;
    };
  }, [reloadKey]);

  return {
    tools,
    loading,
    error,
    refresh: () => setReloadKey((key) => key + 1),
  };
}

function getParameterNames(parameters: Record<string, unknown>): string[] {
  const properties = parameters.properties;
  return properties !== null &&
    typeof properties === "object" &&
    !Array.isArray(properties)
    ? Object.keys(properties)
    : [];
}

function PluginNodeConfig({
  node,
  onUpdate,
}: {
  node: WorkflowNodeType;
  onUpdate: NodeConfigPanelProps["onUpdate"];
}) {
  const navigate = useNavigate();
  const pluginData = node.data as PluginNodeData;
  const { tools, loading, error, refresh } = usePluginTools();
  const [search, setSearch] = useState("");
  const normalizedSearch = search.trim().toLowerCase();
  const filteredTools = tools.filter(({ plugin, tool }) => {
    if (!normalizedSearch) return true;
    return (
      plugin.name.toLowerCase().includes(normalizedSearch) ||
      tool.name.toLowerCase().includes(normalizedSearch) ||
      tool.description.toLowerCase().includes(normalizedSearch)
    );
  });

  const selectTool = ({ tool }: PluginToolOption) => {
    const parameterNames = getParameterNames(tool.parameters);
    onUpdate(node.id, "toolName", tool.code);
    onUpdate(
      node.id,
      "inputs",
      parameterNames.map((name) => ({ name, value: "" })),
    );
  };

  return (
    <>
      <h4>插件配置</h4>

      <label>搜索已安装插件工具</label>
      <input
        type="text"
        value={search}
        placeholder="搜索插件名称、工具名称或描述"
        onChange={(event) => setSearch(event.target.value)}
      />

      <div className="plugin-tool-picker">
        <div className="plugin-tool-picker__header">
          <span>
            {loading
              ? "正在加载插件工具…"
              : `共 ${tools.length} 个可用工具`}
          </span>
          <button
            type="button"
            className="plugin-tool-picker__refresh"
            onClick={refresh}
            disabled={loading}
          >
            刷新
          </button>
        </div>

        {error && <p className="node-drawer__hint node-drawer__hint--warn">{error}</p>}

        {!loading && filteredTools.length > 0 && (
          <div className="plugin-tool-picker__list">
            {filteredTools.map(({ plugin, tool }) => {
              return (
                <button
                  key={`${plugin.id}-${tool.id}`}
                  type="button"
                  className={`plugin-tool-option${
                    pluginData.toolName === tool.code
                      ? " plugin-tool-option--selected"
                      : ""
                  }`}
                  onClick={() => selectTool({ plugin, tool })}
                >
                  <strong>{tool.name}</strong>
                  <span>{plugin.name}</span>
                  <p>{tool.description || "暂无工具描述"}</p>
                </button>
              );
            })}
          </div>
        )}

        {!loading && filteredTools.length === 0 && (
          <div className="plugin-tool-picker__empty">
            <span>{search ? "没有匹配的工具" : "暂无可用的插件工具"}</span>
            <button type="button" onClick={() => navigate("/app/plugin")}>
              前往插件市场
            </button>
          </div>
        )}
      </div>

      {pluginData.toolName && (
        <p className="node-drawer__hint">
          当前工具：{pluginData.toolName}
        </p>
      )}

      <label>插件工具名称</label>
      <input
        type="text"
        value={pluginData.toolName ?? ""}
        placeholder="例如：get_weather"
        onChange={(event) =>
          onUpdate(node.id, "toolName", event.target.value)
        }
      />

      <h4>输入参数</h4>
      <p className="workflow-variable-hint">{VARIABLE_REFERENCE_HINT}</p>

      <button
        type="button"
        className="start-add-input-button"
        onClick={() => {
          const inputs = pluginData.inputs ?? [];
          let number = 1;
          let newName = `param_${number}`;

          while (inputs.some((input) => input.name === newName)) {
            number++;
            newName = `param_${number}`;
          }

          onUpdate(node.id, "inputs", [
            ...inputs,
            { name: newName, value: "" },
          ]);
        }}
      >
        + 添加输入参数
      </button>

      {(pluginData.inputs ?? []).map((input, index, inputs) => (
        <div
          className="start-input-item"
          key={`${node.id}-plugin-input-${index}`}
        >
          <label>参数名称</label>
          <input
            type="text"
            value={input.name}
            onChange={(event) => {
              const updatedInputs = [...inputs];
              updatedInputs[index] = {
                ...input,
                name: event.target.value,
              };
              onUpdate(node.id, "inputs", updatedInputs);
            }}
          />

          <label>参数值 / 变量引用</label>
          <textarea
            value={input.value ?? ""}
            placeholder="例如：{{上游节点ID.city}}"
            onChange={(event) => {
              const updatedInputs = [...inputs];
              updatedInputs[index] = {
                ...input,
                value: event.target.value,
              };
              onUpdate(node.id, "inputs", updatedInputs);
            }}
          />

          <button
            type="button"
            className="start-delete-input-button"
            onClick={() => {
              onUpdate(
                node.id,
                "inputs",
                inputs.filter((_, currentIndex) => currentIndex !== index),
              );
            }}
          >
            删除参数
          </button>
        </div>
      ))}

      <h4>输出定义</h4>
      <WorkflowOutputFields
        nodeId={node.id}
        outputs={pluginData.outputs}
        showType
        onChange={(outputs) => onUpdate(node.id, "outputs", outputs)}
      />
    </>
  );
}

export default function NodeConfigPanel({
  node,
  title,
  onUpdate,
  onClose,
  onSelectNode,
  onCreateLoopBody,
  onRemoveLoopBody,
  loopBodyNode,
}: NodeConfigPanelProps) {
  const { models, loading } = useChatModels();
  const [loopBodyType, setLoopBodyType] = useState<WorkflowNodeKind>("llm");
  const selectedModelId =
    "modelConfigId" in node.data &&
    typeof node.data.modelConfigId === "string"
      ? node.data.modelConfigId
      : "";
  const loopData = node.type === "loop" ? (node.data as LoopNodeData) : null;

  return (
    <aside className="node-drawer">
      <div className="node-drawer__header">
        <h3>{title}</h3>

        <button
          type="button"
          aria-label="关闭节点配置"
          title="关闭节点配置"
          onClick={() => {
            onClose();
          }}
        >
          <svg viewBox="0 0 24 24" aria-hidden="true">
            <path d="m7 7 10 10M17 7 7 17" />
          </svg>
        </button>
      </div>

      <div className="node-drawer__content">
        {node.type === "llm" && (
          <>
            <label>模型配置</label>
            <select
              value={selectedModelId}
              disabled={loading}
              onChange={(event) => {
                const modelConfigId = event.target.value || undefined;
                const selectedModel = models.find((item) => item.id === modelConfigId);
                onUpdate(node.id, "modelConfigId", modelConfigId);
                onUpdate(node.id, "model", selectedModel?.modelName ?? "");
              }}
            >
              <option value="">{loading ? "正在加载模型…" : "请选择模型配置"}</option>
              {models.map((item) => (
                <option key={item.id} value={item.id}>
                  {item.name} · {item.modelName}
                </option>
              ))}
            </select>
            {!loading && models.length === 0 && (
              <p className="node-drawer__hint">
                暂无可用对话模型，请先在「模型管理」中创建并启用模型配置。
              </p>
            )}
            {!loading && models.length > 0 && !selectedModelId && (
              <p className="node-drawer__hint node-drawer__hint--warn">
                当前节点未绑定模型配置，运行前请选择模型。
              </p>
            )}

            <label>System Prompt</label>
            <textarea
              value={node.data.systemPrompt ?? ""}
              placeholder="请输入 System Prompt"
              onChange={(event) =>
                onUpdate(node.id, "systemPrompt", event.target.value)
              }
            />

            <label>User Prompt</label>
            <textarea
              value={node.data.userPrompt ?? ""}
              placeholder="例如：请总结 {{上游节点ID.output}}"
              onChange={(event) =>
                onUpdate(node.id, "userPrompt", event.target.value)
              }
            />
            <p className="workflow-variable-hint">{VARIABLE_REFERENCE_HINT}</p>

            <h4>输出定义</h4>
            <WorkflowOutputFields
              nodeId={node.id}
              outputs={node.data.outputs}
              showType
              onChange={(outputs) => onUpdate(node.id, "outputs", outputs)}
            />
          </>
        )}

        {node.type === "knowledge" && (
          <>
            <label>知识库 ID</label>
            <input
              type="text"
              value={node.data.kbId ?? ""}
              placeholder="请输入知识库 ID"
              onChange={(event) =>
                onUpdate(
                  node.id,
                  "kbId",
                  event.target.value === ""
                    ? undefined
                    : event.target.value,
                )
              }
            />

            <label>检索问题</label>
            <textarea
              value={node.data.query ?? ""}
              placeholder="例如：查询 {{上游节点ID.output}} 的相关资料"
              onChange={(event) =>
                onUpdate(node.id, "query", event.target.value)
              }
            />
            <p className="workflow-variable-hint">{VARIABLE_REFERENCE_HINT}</p>

            <label>返回结果数量（Top K）</label>
            <input
              type="number"
              min={1}
              value={node.data.topK ?? ""}
              onChange={(event) =>
                onUpdate(
                  node.id,
                  "topK",
                  event.target.value === ""
                    ? undefined
                    : Number(event.target.value),
                )
              }
            />

            <label>最低相似度（Min Score）</label>
            <input
              type="number"
              min={0}
              max={1}
              step={0.1}
              value={node.data.minScore ?? 0.5}
              onChange={(event) =>
                onUpdate(node.id, "minScore", Number(event.target.value))
              }
            />
          </>
        )}

        {node.type === "condition" && (
          <>
            <label>左侧值 / 变量引用</label>
            <textarea
              value={(node.data as ConditionNodeData).left ?? ""}
              placeholder="取具体字段，例如：{{上游节点ID.count}}（不要写 .output，那会取到整段 JSON）"
              onChange={(event) =>
                onUpdate(node.id, "left", event.target.value)
              }
            />

            <label>比较方式</label>
            <select
              value={(node.data as ConditionNodeData).op ?? "notEmpty"}
              onChange={(event) =>
                onUpdate(node.id, "op", event.target.value)
              }
            >
              <option value="notEmpty">非空</option>
              <option value="equals">等于</option>
              <option value="contains">包含</option>
              <option value="gt">大于</option>
              <option value="lt">小于</option>
            </select>

            <label>右侧比较值</label>
            <input
              type="text"
              value={(node.data as ConditionNodeData).right ?? ""}
              disabled={(node.data as ConditionNodeData).op === "notEmpty"}
              placeholder="按字面量比较，不使用变量引用"
              onChange={(event) =>
                onUpdate(node.id, "right", event.target.value)
              }
            />

            <p className="workflow-variable-hint">{VARIABLE_REFERENCE_HINT}</p>
            <p className="node-drawer__hint">
              条件节点固定输出“是/否”分支，连线时请选择对应出口。
            </p>
          </>
        )}

        {node.type === "plugin" && (
          <PluginNodeConfig node={node} onUpdate={onUpdate} />
        )}

        {loopData && (
          <>
            <label>循环模式</label>
            <select
              value={loopData.mode ?? "array"}
              onChange={(event) => onUpdate(node.id, "mode", event.target.value)}
            >
              <option value="array">遍历数组</option>
              <option value="count">固定次数</option>
            </select>

            {(loopData.mode ?? "array") === "count" ? (
              <>
                <label>循环次数</label>
                <input
                  type="number"
                  min={1}
                  value={loopData.count ?? 3}
                  onChange={(event) => {
                    const next = Number(event.target.value);
                    onUpdate(node.id, "count", Number.isFinite(next) ? next : 1);
                  }}
                />
              </>
            ) : (
              <>
                <label>循环数组 / 变量引用</label>
                <textarea
                  value={loopData.items ?? ""}
                  placeholder="例如：{{start.users}}"
                  onChange={(event) => onUpdate(node.id, "items", event.target.value)}
                />
                <p className="workflow-variable-hint">
                  引用会被解析成 JSON 数组；直接填数组文本也可以，例如 ["上海","北京"]。
                </p>
              </>
            )}

            <label>当前项变量名</label>
            <input
              type="text"
              value={loopData.itemVar ?? "item"}
              placeholder="item"
              onChange={(event) => onUpdate(node.id, "itemVar", event.target.value)}
            />
            <p className="workflow-variable-hint">
              循环体节点里用 {"{{item.字段}}"} 取当前项，用{" "}
              {`{{${node.id}._iteration}}`} 取轮次（1 起）。
            </p>

            <label>最大执行轮数</label>
            <input
              type="number"
              min={1}
              max={100}
              value={loopData.maxIterations ?? 20}
              onChange={(event) => {
                const next = Number(event.target.value);
                onUpdate(
                  node.id,
                  "maxIterations",
                  Number.isFinite(next) ? next : 20
                );
              }}
            />
            <p className="workflow-variable-hint">
              默认 20，后端最大夹到 100；超出上限的数组只跑前 N 项。
            </p>

            <label>单轮失败处理</label>
            <select
              value={loopData.onItemError ?? "fail"}
              onChange={(event) => onUpdate(node.id, "onItemError", event.target.value)}
            >
              <option value="fail">中断整条运行</option>
              <option value="continue">记录失败并继续下一轮</option>
            </select>

            <h4>循环体</h4>
            {loopBodyNode ? (
              <>
                <p className="node-drawer__hint">
                  {loopBodyNode.data.label ?? loopBodyNode.type}
                  （{loopBodyNode.type}）
                </p>
                <div style={{ display: "flex", gap: 8, marginTop: 8, flexWrap: "wrap" }}>
                  <button
                    type="button"
                    className="start-add-input-button"
                    onClick={() => onSelectNode?.(loopBodyNode.id)}
                  >
                    配置循环体节点
                  </button>
                  <button
                    type="button"
                    className="start-delete-input-button"
                    onClick={() => onRemoveLoopBody?.(node.id)}
                  >
                    移除循环体
                  </button>
                </div>
              </>
            ) : (
              <p className="node-drawer__hint">
                {loopData.bodyNode
                  ? `循环体节点不存在：${loopData.bodyNode}`
                  : "尚未设置循环体"}
              </p>
            )}

            <label>循环体节点类型</label>
            <select
              value={loopBodyType}
              onChange={(event) =>
                setLoopBodyType(event.target.value as WorkflowNodeKind)
              }
            >
              {LOOP_BODY_OPTIONS.map((option) => (
                <option key={option.type} value={option.type}>
                  {option.label}
                </option>
              ))}
            </select>
            <button
              type="button"
              className="start-add-input-button"
              onClick={() => onCreateLoopBody?.(node.id, loopBodyType)}
            >
              {loopBodyNode ? "更换循环体" : "添加循环体节点"}
            </button>
            <p className="node-drawer__hint">
              循环体是画布里的普通节点，只通过 bodyNode 绑定；它不能连接主流程连线。
            </p>
          </>
        )}

        {node.type === "http" && (
          <>
            <label>请求地址</label>
            <input
              type="text"
              value={(node.data as HttpNodeData).url ?? ""}
              placeholder="https://api.example.com/path"
              onChange={(event) => onUpdate(node.id, "url", event.target.value)}
            />
            <p className="node-drawer__hint">
              仅支持 https，禁止内网、回环与 localhost 地址；保存时由后端校验。
            </p>

            <label>请求方法</label>
            <select
              value={(node.data as HttpNodeData).method ?? "GET"}
              onChange={(event) => onUpdate(node.id, "method", event.target.value)}
            >
              {HTTP_METHODS.map((method) => (
                <option key={method} value={method}>
                  {method}
                </option>
              ))}
            </select>

            <h4>请求头</h4>
            <button
              type="button"
              className="start-add-input-button"
              onClick={() => {
                const headers = (node.data as HttpNodeData).headers ?? [];
                onUpdate(node.id, "headers", [...headers, { name: "", value: "" }]);
              }}
            >
              + 添加请求头
            </button>
            {((node.data as HttpNodeData).headers ?? []).map((header, index, headers) => (
              <div className="start-input-item" key={`${node.id}-header-${index}`}>
                <label>名称</label>
                <input
                  type="text"
                  value={header.name}
                  placeholder="例如：Authorization"
                  onChange={(event) => {
                    const updated = [...headers];
                    updated[index] = { ...header, name: event.target.value };
                    onUpdate(node.id, "headers", updated);
                  }}
                />

                <label>值</label>
                <input
                  type="text"
                  value={header.value}
                  placeholder="例如：Bearer xxx 或 {{上游节点ID.token}}"
                  onChange={(event) => {
                    const updated = [...headers];
                    updated[index] = { ...header, value: event.target.value };
                    onUpdate(node.id, "headers", updated);
                  }}
                />

                <button
                  type="button"
                  className="start-delete-input-button"
                  onClick={() =>
                    onUpdate(
                      node.id,
                      "headers",
                      headers.filter((_, currentIndex) => currentIndex !== index),
                    )
                  }
                >
                  删除请求头
                </button>
              </div>
            ))}

            <label>请求体</label>
            <textarea
              value={(node.data as HttpNodeData).body ?? ""}
              placeholder='例如：{"city":"{{上游节点ID.output}}"}'
              onChange={(event) => onUpdate(node.id, "body", event.target.value)}
            />
            {((node.data as HttpNodeData).method ?? "GET") === "GET" ||
            ((node.data as HttpNodeData).method ?? "GET") === "DELETE" ? (
              <p className="node-drawer__hint node-drawer__hint--warn">
                当前方法会忽略请求体，上面的内容不会随请求发送。
              </p>
            ) : null}

            <label>超时（毫秒）</label>
            <HttpTimeoutInput
              value={(node.data as HttpNodeData).timeoutMs ?? HTTP_TIMEOUT_DEFAULT}
              onChange={(next) => onUpdate(node.id, "timeoutMs", next)}
            />

            <label
              style={{
                display: "flex",
                alignItems: "center",
                gap: 8,
                marginTop: 12,
                cursor: "pointer",
              }}
            >
              <input
                type="checkbox"
                checked={(node.data as HttpNodeData).allowNon2xx ?? false}
                onChange={(event) =>
                  onUpdate(node.id, "allowNon2xx", event.target.checked)
                }
                style={{ width: "auto" }}
              />
              允许非 2xx 响应
            </label>
            <p className="node-drawer__hint">
              关闭时 4xx/5xx 视为运行失败；开启后仍返回响应体，由下游自行判断。
            </p>
            <p className="workflow-variable-hint">{VARIABLE_REFERENCE_HINT}</p>
          </>
        )}

        {node.type === "assign" && (
          <>
            <h4>变量赋值</h4>
            <p className="workflow-variable-hint">{VARIABLE_REFERENCE_HINT}</p>

            <button
              type="button"
              className="start-add-input-button"
              onClick={() => {
                const assignments = (node.data as AssignNodeData).assignments ?? [];
                onUpdate(node.id, "assignments", [
                  ...assignments,
                  { name: "", value: "" },
                ]);
              }}
            >
              + 添加赋值
            </button>

            {((node.data as AssignNodeData).assignments ?? []).map(
              (assignment, index, assignments) => (
                <div className="start-input-item" key={`${node.id}-assign-${index}`}>
                  <label>变量名</label>
                  <input
                    type="text"
                    value={assignment.name}
                    placeholder="例如：city"
                    onChange={(event) => {
                      const updated = [...assignments];
                      updated[index] = { ...assignment, name: event.target.value };
                      onUpdate(node.id, "assignments", updated);
                    }}
                  />

                  <label>变量值</label>
                  <input
                    type="text"
                    value={assignment.value}
                    placeholder="例如：{{http_1.body}}"
                    onChange={(event) => {
                      const updated = [...assignments];
                      updated[index] = { ...assignment, value: event.target.value };
                      onUpdate(node.id, "assignments", updated);
                    }}
                  />

                  <button
                    type="button"
                    className="start-delete-input-button"
                    onClick={() =>
                      onUpdate(
                        node.id,
                        "assignments",
                        assignments.filter((_, currentIndex) => currentIndex !== index),
                      )
                    }
                  >
                    删除赋值
                  </button>
                </div>
              ),
            )}
            <p className="node-drawer__hint">
              变量值一律按字符串输出，下游用 {"{{本节点ID.变量名}}"} 引用。
            </p>
          </>
        )}

        {node.type === "end" && (
          <>
            <h4>输出参数</h4>
            <WorkflowOutputFields
              nodeId={node.id}
              outputs={node.data.outputs}
              showValue
              onChange={(outputs) => onUpdate(node.id, "outputs", outputs)}
            />
          </>
        )}

        {node.type === "start" && (
          <>
            <h4>输入参数</h4>

            <button
              className="start-add-input-button"
              type="button"
              onClick={() => {
                const currentInputs = Array.isArray(node.data.inputs)
                  ? node.data.inputs
                  : [];

                // 找到尚未使用的参数名称
                let number = 1;
                let newName = `input_${number}`;

                while (currentInputs.some((input) => input.name === newName)) {
                  number++;
                  newName = `input_${number}`;
                }

                const newInput = {
                  name: newName,
                  type: "string",
                  required: false,
                  description: "",
                };

                onUpdate(node.id, "inputs", [...currentInputs, newInput]);
              }}
            >
              + 添加输入参数
            </button>

            {(() => {
              const inputItems = [];
              const inputs = Array.isArray(node.data.inputs)
                ? node.data.inputs
                : [];

              for (let index = 0; index < inputs.length; index++) {
                const input = inputs[index];

                inputItems.push(
                  <div className="start-input-item" key={index}>
                    <label>参数名称</label>
                    <input
                      type="text"
                      value={input.name ?? ""}
                      onChange={(event) => {
                        const updatedInputs = [...inputs];
                        updatedInputs[index] = {
                          ...input,
                          name: event.target.value,
                        };
                        onUpdate(node.id, "inputs", updatedInputs);
                      }}
                    />

                    <label>数据类型</label>
                    <select
                      value={input.type ?? "string"}
                      onChange={(event) => {
                        const updatedInputs = [...inputs];
                        updatedInputs[index] = {
                          ...input,
                          type: event.target.value,
                        };
                        onUpdate(node.id, "inputs", updatedInputs);
                      }}
                    >
                      <option value="string">字符串（string）</option>
                      <option value="number">数字（number）</option>
                      <option value="boolean">布尔值（boolean）</option>
                      <option value="file">文件（file）</option>
                    </select>

                    <label>是否必填</label>
                    <input
                      type="checkbox"
                      checked={input.required ?? false}
                      onChange={(event) => {
                        const updatedInputs = [...inputs];
                        updatedInputs[index] = {
                          ...input,
                          required: event.target.checked,
                        };
                        onUpdate(node.id, "inputs", updatedInputs);
                      }}
                    />

                    <label>参数说明</label>
                    <textarea
                      value={input.description ?? ""}
                      placeholder="请输入参数说明"
                      onChange={(event) => {
                        const updatedInputs = [...inputs];
                        updatedInputs[index] = {
                          ...input,
                          description: event.target.value,
                        };
                        onUpdate(node.id, "inputs", updatedInputs);
                      }}
                    />

                    <button
                      className="start-delete-input-button"
                      type="button"
                      onClick={() => {
                        const currentInputs = Array.isArray(node.data.inputs)
                          ? node.data.inputs
                          : [];

                        const updatedInputs = currentInputs.filter(
                          (_, i) => i !== index,
                        );

                        onUpdate(node.id, "inputs", updatedInputs);
                      }}
                    >
                      删除参数
                    </button>
                  </div>,
                );
              }

              return inputItems;
            })()}
          </>
        )}
      </div>
    </aside>
  );
}
