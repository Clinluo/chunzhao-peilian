package com.peilian.interview.internal.dto;

import java.util.List;

/**
 * POST /api/v1/admin/questions/import 响应（docs/04 2.5）：
 * 合法行逐行入库并计入 imported；不合法的行不阻断其他行，计入 failed 并在 errors 中给出
 * 行号（从 1 开始，空行也占行号）与原因。
 */
public record QuestionImportResult(int imported, int failed, List<ImportError> errors) {

    public QuestionImportResult {
        errors = errors == null ? List.of() : List.copyOf(errors);
    }

    /** 单行导入失败明细。 */
    public record ImportError(int line, String message) {
    }
}
