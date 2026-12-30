package com.teasmart.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;

public class SpecDTO {

    private Long id;

    @NotBlank(message = "规格类型不能为空")
    @Size(max = 20, message = "规格类型长度不能超过 20 个字符")
    private String specType;

    @NotBlank(message = "规格名称不能为空")
    @Size(max = 50, message = "规格名称长度不能超过 50 个字符")
    private String specName;

    @NotNull(message = "规格加价不能为空")
    @DecimalMin(value = "0.00", message = "规格加价不能为负数")
    private BigDecimal priceDiff = BigDecimal.ZERO;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getSpecType() { return specType; }
    public void setSpecType(String specType) { this.specType = specType; }
    public String getSpecName() { return specName; }
    public void setSpecName(String specName) { this.specName = specName; }
    public BigDecimal getPriceDiff() { return priceDiff; }
    public void setPriceDiff(BigDecimal priceDiff) { this.priceDiff = priceDiff; }
}
