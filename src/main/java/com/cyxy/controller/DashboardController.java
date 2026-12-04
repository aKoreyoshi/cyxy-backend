package com.cyxy.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.cyxy.common.Result;
import com.cyxy.mapper.ProductMapper;
import com.cyxy.mapper.ProfitCalcResultMapper;
import com.cyxy.model.entity.Product;
import com.cyxy.model.entity.ProfitCalcResult;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;

/**
 * 首页工作台真实业务统计接口（只读，不落库、不新增表）。
 * 统计来源：product（在库产品 / 已选品 / 配送状态分布）+ profit_calc_result（测算平均利润率）。
 */
@RestController
@RequestMapping("/api/dashboard")
@RequiredArgsConstructor
public class DashboardController {

    private final ProductMapper productMapper;
    private final ProfitCalcResultMapper profitCalcResultMapper;

    @GetMapping("/summary")
    public Result<DashboardSummaryVO> summary() {
        List<Product> products = productMapper.selectList(
                new LambdaQueryWrapper<Product>()
                        .select(Product::getId, Product::getStatus, Product::getDeliveryStatus)
        );
        int totalProducts = products.size();
        int selectedProducts = 0;
        int deliveredCount = 0;
        int inTransitCount = 0;
        int notSetCount = 0;

        for (Product p : products) {
            if ("SELECTED".equalsIgnoreCase(p.getStatus())) {
                selectedProducts++;
            }
            String ds = p.getDeliveryStatus();
            if ("EARLY".equalsIgnoreCase(ds) || "ON_TIME".equalsIgnoreCase(ds) || "LATE".equalsIgnoreCase(ds)) {
                deliveredCount++;
            } else if ("IN_TRANSIT".equalsIgnoreCase(ds)) {
                inTransitCount++;
            } else {
                notSetCount++;
            }
        }

        int deliveredPct = 0;
        int inTransitPct = 0;
        int notSetPct = 0;
        if (totalProducts > 0) {
            deliveredPct = (int) Math.round(deliveredCount * 100.0 / totalProducts);
            inTransitPct = (int) Math.round(inTransitCount * 100.0 / totalProducts);
            notSetPct = Math.max(0, 100 - deliveredPct - inTransitPct);
        }

        // 统计利润测算结果平均利润率（margin_rate 存小数 0~1，转为百分比保留 1 位小数）
        List<ProfitCalcResult> results = profitCalcResultMapper.selectList(
                new LambdaQueryWrapper<ProfitCalcResult>()
                        .isNotNull(ProfitCalcResult::getMarginRate)
                        .select(ProfitCalcResult::getMarginRate)
        );
        Double avgMarginPct = null;
        if (!results.isEmpty()) {
            BigDecimal sum = BigDecimal.ZERO;
            for (ProfitCalcResult r : results) {
                sum = sum.add(r.getMarginRate());
            }
            avgMarginPct = sum
                    .divide(BigDecimal.valueOf(results.size()), 6, RoundingMode.HALF_UP)
                    .multiply(BigDecimal.valueOf(100))
                    .setScale(1, RoundingMode.HALF_UP)
                    .doubleValue();
        }

        return Result.ok(new DashboardSummaryVO(
                totalProducts,
                selectedProducts,
                deliveredCount,
                inTransitCount,
                notSetCount,
                deliveredPct,
                inTransitPct,
                notSetPct,
                avgMarginPct
        ));
    }

    public record DashboardSummaryVO(
            int totalProducts,
            int selectedProducts,
            int deliveredCount,
            int inTransitCount,
            int notSetCount,
            int deliveredPct,
            int inTransitPct,
            int notSetPct,
            Double avgMarginPct
    ) {
    }
}
