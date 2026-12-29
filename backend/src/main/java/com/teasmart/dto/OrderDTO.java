package com.teasmart.dto;

import jakarta.validation.constraints.Size;

public class OrderDTO {

    @Size(max = 255, message = "备注长度不能超过255")
    private String remark;

    public String getRemark() { return remark; }
    public void setRemark(String remark) { this.remark = remark; }
}
