package com.ruoyi.common.utils.poi;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.util.Arrays;
import java.util.List;

import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletResponse;

import com.ruoyi.common.core.domain.entity.SysDictData;

/**
 * 覆盖 ExcelUtil 的导出 / 导入往返。
 *
 * <p>导出走的是 HttpServletResponse 的真实路径（创建 workbook、写响应流、关闭），
 * 只做编译和冒烟测试覆盖不到这段；依赖升级（如 poi 4.1.2 → 5.4.0）时这里是第一道防线。
 */
class ExcelExportImportTest
{
    private static final String SHEET_NAME = "字典数据";

    @Test
    void exportProducesReadableWorkbookAndImportRoundTrips() throws Exception
    {
        List<SysDictData> source = Arrays.asList(dictData(1L, "男", "0"), dictData(2L, "女", "1"));

        MockHttpServletResponse response = new MockHttpServletResponse();
        new ExcelUtil<>(SysDictData.class).exportExcel(response, source, SHEET_NAME);

        byte[] bytes = response.getContentAsByteArray();
        assertTrue(bytes.length > 0, "导出的响应体不能为空");
        // xlsx 是 zip 包，合法文件前两字节必须是 PK
        assertEquals('P', (char) bytes[0]);
        assertEquals('K', (char) bytes[1]);

        try (Workbook workbook = WorkbookFactory.create(new ByteArrayInputStream(bytes)))
        {
            Sheet sheet = workbook.getSheetAt(0);
            assertEquals(SHEET_NAME, sheet.getSheetName());
            assertNotNull(findHeaderRow(sheet, "字典标签"), "表头缺少「字典标签」列");
        }

        List<SysDictData> imported = new ExcelUtil<>(SysDictData.class)
                .importExcel(new ByteArrayInputStream(bytes));
        assertEquals(2, imported.size());
        assertEquals("男", imported.get(0).getDictLabel());
        assertEquals("0", imported.get(0).getDictValue());
        assertEquals("女", imported.get(1).getDictLabel());
    }

    private static SysDictData dictData(Long code, String label, String value)
    {
        SysDictData data = new SysDictData();
        data.setDictCode(code);
        data.setDictSort(code);
        data.setDictLabel(label);
        data.setDictValue(value);
        data.setDictType("sys_user_sex");
        data.setIsDefault("N");
        data.setStatus("0");
        return data;
    }

    private static Row findHeaderRow(Sheet sheet, String headerName)
    {
        for (int i = 0; i <= sheet.getLastRowNum() && i < 5; i++)
        {
            Row row = sheet.getRow(i);
            if (row == null)
            {
                continue;
            }
            for (Cell cell : row)
            {
                if (headerName.equals(cell.toString()))
                {
                    return row;
                }
            }
        }
        return null;
    }
}
