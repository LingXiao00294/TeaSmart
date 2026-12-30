package com.teasmart.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public class BannerDTO {

    @NotBlank(message = "图片不能为空")
    @Size(max = 255, message = "图片地址长度不能超过 255 个字符")
    private String image;

    @Size(max = 255, message = "跳转链接长度不能超过 255 个字符")
    private String link;

    @Min(value = 0, message = "排序不能为负数")
    private Integer sortOrder;

    @Min(value = 0, message = "状态无效")
    @Max(value = 1, message = "状态无效")
    private Integer status;

    public String getImage() { return image; }
    public void setImage(String image) { this.image = image; }
    public String getLink() { return link; }
    public void setLink(String link) { this.link = link; }
    public Integer getSortOrder() { return sortOrder; }
    public void setSortOrder(Integer sortOrder) { this.sortOrder = sortOrder; }
    public Integer getStatus() { return status; }
    public void setStatus(Integer status) { this.status = status; }
}
