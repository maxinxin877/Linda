import type { WorkflowInputField } from "../types/workflow";

const supportedTypes = new Set(["string", "number", "boolean"]);

export function getRunParameterConfigurationErrors(
  inputs: WorkflowInputField[],
): string[] {
  const emptyNames = inputs.filter((input) => !input.name.trim());
  const duplicateNames = inputs.filter(
    (input, index) =>
      inputs.findIndex((item) => item.name === input.name) !== index,
  );
  const unsupportedTypes = inputs.filter(
    (input) => !supportedTypes.has(input.type),
  );

  return [
    emptyNames.length > 0 ? "存在未填写名称的开始节点参数" : "",
    duplicateNames.length > 0 ? "开始节点参数名称不能重复" : "",
    unsupportedTypes.length > 0
      ? `当前暂不支持输入类型：${Array.from(
          new Set(unsupportedTypes.map((input) => input.type)),
        ).join("、")}`
      : "",
  ].filter(Boolean);
}

export function buildWorkflowInputParams(
  inputs: WorkflowInputField[],
  values: Record<string, string>,
): {
  inputParams?: Record<string, unknown>;
  error?: string;
} {
  const configurationErrors = getRunParameterConfigurationErrors(inputs);

  if (configurationErrors.length > 0) {
    return { error: configurationErrors.join("；") };
  }

  const missing: string[] = [];
  const invalidNumbers: string[] = [];
  const inputParams: Record<string, unknown> = {};

  for (const input of inputs) {
    const rawValue = values[input.name] ?? "";
    const isEmpty = rawValue.trim() === "";

    if (input.required && isEmpty) {
      missing.push(input.name);
      continue;
    }

    if (isEmpty) {
      continue;
    }

    if (input.type === "number") {
      const numberValue = Number(rawValue);

      if (!Number.isFinite(numberValue)) {
        invalidNumbers.push(input.name);
        continue;
      }

      inputParams[input.name] = numberValue;
    } else if (input.type === "boolean") {
      inputParams[input.name] = rawValue === "true";
    } else {
      inputParams[input.name] = rawValue;
    }
  }

  const messages = [
    missing.length > 0 ? `请填写必填参数：${missing.join("、")}` : "",
    invalidNumbers.length > 0
      ? `请输入有效数字：${invalidNumbers.join("、")}`
      : "",
  ].filter(Boolean);

  return messages.length > 0 ? { error: messages.join("；") } : { inputParams };
}
