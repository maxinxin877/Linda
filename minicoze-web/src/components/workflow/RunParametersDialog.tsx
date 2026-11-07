import { useState } from "react";
import {
  Alert,
  Input,
  InputNumber,
  Modal,
  Select,
  Space,
  Typography,
} from "antd";
import ErrorToast from "../status/ErrorToast";
import type { WorkflowInputField } from "../../types/workflow";
import {
  buildWorkflowInputParams,
  getRunParameterConfigurationErrors,
} from "../../utils/workflowRunParams";

type RunParametersDialogProps = {
  inputs: WorkflowInputField[];
  running: boolean;
  onCancel: () => void;
  onSubmit: (inputParams: Record<string, unknown>) => void;
};

export default function RunParametersDialog({
  inputs,
  running,
  onCancel,
  onSubmit,
}: RunParametersDialogProps) {
  const [values, setValues] = useState<Record<string, string>>(() =>
    Object.fromEntries(inputs.map((input) => [input.name, ""])),
  );
  const [validationError, setValidationError] = useState("");

  const configurationErrors = getRunParameterConfigurationErrors(inputs);

  const updateValue = (name: string, value: string) => {
    setValues((current) => ({ ...current, [name]: value }));
    setValidationError("");
  };

  const handleSubmit = () => {
    if (running || configurationErrors.length > 0) {
      return;
    }

    const result = buildWorkflowInputParams(inputs, values);

    if (!result.inputParams) {
      setValidationError(result.error ?? "运行参数校验失败");
      return;
    }

    onSubmit(result.inputParams);
  };

  return (
    <>
      <Modal
        open
        title="填写运行参数"
        onCancel={onCancel}
        closable={!running}
        keyboard={!running}
        maskClosable={!running}
        confirmLoading={running}
        okText={running ? "运行中..." : "确认运行"}
        cancelText="取消"
        onOk={handleSubmit}
        cancelButtonProps={{ disabled: running }}
        okButtonProps={{
          disabled: configurationErrors.length > 0,
        }}
        width={520}
      >
        <Typography.Paragraph type="secondary">
          以下参数来自开始节点配置。
        </Typography.Paragraph>

        {configurationErrors.length > 0 && (
          <Alert
            type="warning"
            showIcon
            message={configurationErrors.join("；")}
            style={{ marginBottom: 16 }}
          />
        )}

        <Space direction="vertical" size={16} style={{ width: "100%" }}>
          {inputs.map((input, index) => {
            const id = `run-parameter-${index}`;
            const unsupported =
              input.type !== "string" &&
              input.type !== "number" &&
              input.type !== "boolean";

            return (
              <div className="workflow-run-parameter" key={id}>
                <label htmlFor={id}>
                  <Typography.Text strong>
                    {input.name || `参数 ${index + 1}`}
                  </Typography.Text>
                  <Typography.Text type="secondary">
                    {input.type}
                    {input.required ? " · 必填" : " · 可选"}
                  </Typography.Text>
                </label>

                {input.description && (
                  <Typography.Text type="secondary">
                    {input.description}
                  </Typography.Text>
                )}

                {input.type === "string" && (
                  <Input
                    id={id}
                    value={values[input.name] ?? ""}
                    onChange={(event) =>
                      updateValue(input.name, event.target.value)
                    }
                    disabled={running}
                  />
                )}

                {input.type === "number" && (
                  <InputNumber
                    id={id}
                    value={
                      values[input.name] === ""
                        ? null
                        : Number(values[input.name])
                    }
                    onChange={(value) =>
                      updateValue(
                        input.name,
                        value === null ? "" : String(value),
                      )
                    }
                    disabled={running}
                    style={{ width: "100%" }}
                  />
                )}

                {input.type === "boolean" && (
                  <Select
                    id={id}
                    value={values[input.name] || undefined}
                    onChange={(value) => updateValue(input.name, value)}
                    disabled={running}
                    placeholder="请选择"
                    options={[
                      { value: "true", label: "true" },
                      { value: "false", label: "false" },
                    ]}
                  />
                )}

                {unsupported && (
                  <Alert
                    type="warning"
                    showIcon
                    message="暂不支持该类型的运行输入，请改用 string、number 或 boolean。"
                  />
                )}
              </div>
            );
          })}
        </Space>
      </Modal>

      {validationError && (
        <ErrorToast
          message={validationError}
          onDismiss={() => setValidationError("")}
        />
      )}
    </>
  );
}
