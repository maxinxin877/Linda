import { useEffect, useState } from "react";
import WorkflowOutputFields from "./WorkflowOutputFields";
import type { WorkflowNode as WorkflowNodeType } from "../../types/workflow";
import { getModelConfigs, type ModelConfig } from "../../api/agents";

type NodeConfigPanelProps = {
  node: WorkflowNodeType;
  title: string;
  onUpdate: (nodeId: string, field: string, value: unknown) => void;
  onClose: () => void;
};

let chatModelCache: ModelConfig[] | null = null;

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

export default function NodeConfigPanel({
  node,
  title,
  onUpdate,
  onClose,
}: NodeConfigPanelProps) {
  const { models, loading } = useChatModels();
  const selectedModelId =
    "modelConfigId" in node.data ? (node.data.modelConfigId ?? "") : "";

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
              placeholder="请输入 User Prompt"
              onChange={(event) =>
                onUpdate(node.id, "userPrompt", event.target.value)
              }
            />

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
              type="number"
              value={node.data.kbId ?? ""}
              placeholder="请输入知识库 ID"
              onChange={(event) =>
                onUpdate(
                  node.id,
                  "kbId",
                  event.target.value === ""
                    ? undefined
                    : Number(event.target.value),
                )
              }
            />

            <label>检索问题</label>
            <textarea
              value={node.data.query ?? ""}
              placeholder="请输入检索问题，可使用变量引用"
              onChange={(event) =>
                onUpdate(node.id, "query", event.target.value)
              }
            />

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

        {node.type === "plugin" && (
          <>
            <h4>插件配置</h4>

            <label>插件工具名称</label>
            <input
              type="text"
              value={node.data.toolName ?? ""}
              placeholder="例如：weather__get_weather"
              onChange={(event) =>
                onUpdate(node.id, "toolName", event.target.value)
              }
            />

            <h4>输入参数</h4>

            <button
              type="button"
              className="start-add-input-button"
              onClick={() => {
                const inputs = node.data.inputs ?? [];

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

            {(node.data.inputs ?? []).map((input, index, inputs) => (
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
                  placeholder="例如：{{node_1.city}}"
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
                      inputs.filter((_, i) => i !== index),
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
              outputs={node.data.outputs}
              showType
              onChange={(outputs) => onUpdate(node.id, "outputs", outputs)}
            />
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
