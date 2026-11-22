package com.cyxy.model.dto;

import lombok.Data;

import java.math.BigDecimal;

/**
 * @author: Koreyoshi
 * @description:
 * @version: 1.0
 * @date: 2026年11月03日, 23:17:36
 */

@Data
public class ProfitCalcFormDTO {

    private Long productId;              // 可空：没选产品
    private String planName;
    private String sizeUnit = "cm";
    private BigDecimal length, width, height;
    private BigDecimal weightKg;         // 含包装实重（前端标签改，字段名不动）
    private BigDecimal purchaseCost;
    private BigDecimal adRate, vatRate, miscRate;      // 百分制：15 = 15%
    private Integer volumeDivisor;
    private String logisticsProvider;
    private BigDecimal firstLegPrice;

    /** 配送方式：AMAZON_SEND / SELF_CARRIER；空值按 SELF_CARRIER（历史兼容） */
    private String shippingMethod;

    /** 头程方式 → dict_first_leg_method，仅记录用，不直接参与计算 */
    private String firstLegMethodCode;

    /** 配送总费用 $（当前产品，非整票货件），仅 AMAZON_SEND 参与计算；关联产品时由产品档案带入 */
    private BigDecimal shippingTotalFeeUsd;

    /** 当前产品的件数（不记单票货件总数），仅 AMAZON_SEND 参与计算 */
    private Integer totalUnits;

    /**
     * 配送总费用 ￥（当前产品），仅 SELF_CARRIER（自选承运人）填写。
     * 为什么 prefill 也要把它带出来：后端算「单件头程 = 总运费 ÷ 件数」时按配送方式
     * 在 usd / cny 两列里二选一，老版本后端或前端本地兜底要复算就缺不了这一列；
     * 只带美元那列会让自选承运人模式在旧进程下永远算成 0。
     * 它不参与 calculate()，ProfitPlan 也没有同名列，所以不会落库、不需要 DDL。
     */
    private BigDecimal shippingTotalFeeCny;

    /* ------------------------------------------------------------------ */
    /* 2026-11-22 头程口径重构：两种配送方式统一成「单件头程费用」一个入口     */
    /* ------------------------------------------------------------------ */
    /**
     * 头程费用（单件产品）￥/件，页面输入框。
     *
     * 为什么新增这个字段：页面原来按配送方式分叉 —— SEND 填「总费用($) + 件数」再相除、
     * 自选承运人填「运费单价(元/kg)」再按重量乘算，两套口径无法统一展示，用户还得自己换算。
     * 现在页面上只保留这一个输入：关联产品时由 prefill 用产品档案的
     * 「当前产品总运费 ÷ 商品总数量」算好（SEND 的美元按当时汇率折成人民币），
     * 没关联产品时用户直接手填单件金额。
     *
     * ⚠️ 口径（2026-11-23 用户确认修正）：本字段只是「单件头程成本的新来源」，
     *    **不是最终进总成本的头程费用**。真正进产品总成本 / 前期垫资成本的是
     *    orderQuantity × 本字段，即「头程总费用(单个订单)」。
     *    总成本公式本身没动，只是把代入量从单件换成了整单。
     *
     * ⚠️ 兼容旧调用（历史方案、Java 侧回归测试）：字段为 null 时 calculate() 会
     *    回退到原来的分叉算法（SEND 总费用×汇率÷件数 / 自选 MAX(实重,抛重)×单价），
     *    保证老数据仍能原样复算，不会出现「一升级头程全变 0」。
     */
    private BigDecimal firstLegUnitCostCny;

    /**
     * 商品数量（单个订单内该商品的件数），页面输入框在「关联产品」卡右侧。
     * 与 firstLegUnitCostCny 相乘得到「头程总费用(单个订单)」，这一项才进总成本。
     * ⚠️ null / 缺省按 1 件处理：页面默认就是 1，历史方案与回归基准没这个字段时
     *    整单 = 1 × 单件，数值零漂移；显式填 0 才按 0 件算，不会抛异常。
     */
    private Integer orderQuantity;

    private String commissionCategory;                 // 用户手选，不自动带出
    private String returnCategory;                     // 可从产品带出
    private BigDecimal returnRate;                     // 百分制
    private BigDecimal returnFeeUsd;
    private BigDecimal storageFeeUsd;                  // 合仓费
    private BigDecimal inboundConfigFeeUsd;           // 新增，默认填 0
    private BigDecimal monthlyStorageUsd;             // 新增，默认填 0
    private BigDecimal salePriceUsd;
    private BigDecimal exchangeRate;
    private BigDecimal targetMargin;
    private Boolean useMinCommission;
    private String remark;
}