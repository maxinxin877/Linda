import type { WorkflowOutputField } from "../../types/workflow";

const VARIABLE_REFERENCE_HINT =
  "引用其他节点的数据时，请使用 {{节点ID.字段名}} 格式。节点 ID 可在画布对应节点标题下方查看并复制。";

type WorkflowOutputFieldsProps = {
  nodeId: string;
  outputs: WorkflowOutputField[];
  showType?: boolean;
  showValue?: boolean;
  onChange: (outputs: WorkflowOutputField[]) => void;
};

export default function WorkflowOutputFields({
  nodeId,
  outputs,
  showType = false,
  showValue = false,
  onChange,
}: WorkflowOutputFieldsProps) {
  const addOutput = () => {
    let number = 1;
    let name = `output_${number}`;

    while (outputs.some((output) => output.name === name)) {
      number += 1;
      name = `output_${number}`;
    }

    onChange([
      ...outputs,
      {
        name,
        ...(showType ? { type: "string" } : {}),
        ...(showValue ? { value: "" } : {}),
      },
    ]);
  };

  return (
    <>
      <button
        type="button"
        className="start-add-input-button"
        onClick={addOutput}
      >
        + 添加输出
      </button>

      {showValue && (
        <p className="workflow-variable-hint">{VARIABLE_REFERENCE_HINT}</p>
      )}

      {outputs.map((output, index) => (
        <div className="start-input-item" key={`${nodeId}-output-${index}`}>
          <label>输出名称</label>
          <input
            type="text"
            value={output.name}
            onChange={(event) => {
              const updatedOutputs = [...outputs];
              updatedOutputs[index] = {
                ...output,
                name: event.target.value,
              };
              onChange(updatedOutputs);
            }}
          />

          {showType && (
            <>
              <label>数据类型</label>
              <select
                value={output.type ?? "string"}
                onChange={(event) => {
                  const updatedOutputs = [...outputs];
                  updatedOutputs[index] = {
                    ...output,
                    type: event.target.value,
                  };
                  onChange(updatedOutputs);
                }}
              >
                <option value="string">字符串（string）</option>
                <option value="number">数字（number）</option>
                <option value="boolean">布尔值（boolean）</option>
                <option value="object">对象（object）</option>
                <option value="array">数组（array）</option>
              </select>
            </>
          )}

          {showValue && (
            <>
              <label>输出值 / 变量引用</label>
              <textarea
                value={output.value ?? ""}
                placeholder="例如：{{上游节点ID.output}}"
                onChange={(event) => {
                  const updatedOutputs = [...outputs];
                  updatedOutputs[index] = {
                    ...output,
                    value: event.target.value,
                  };
                  onChange(updatedOutputs);
                }}
              />
            </>
          )}

          <button
            type="button"
            className="start-delete-input-button"
            onClick={() => {
              onChange(outputs.filter((_, itemIndex) => itemIndex !== index));
            }}
          >
            删除输出
          </button>
        </div>
      ))}
    </>
  );
}
