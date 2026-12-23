package com.lumiinsight.modules.project.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

@Data
public class ProjectSaveRequest {
    @NotBlank(message = "项目名称不能为空")
    private String name;
    private String category;
    private Long aspectPackId;
    private ProjectDelivery delivery;
    private String brand;
    private String mainModel;
    private List<String> competitors;
    private List<String> keywords;
    private List<String> platforms;
    private Map<String, String> channelProducts;
    private Map<String, Map<String, String>> competitorChannelProducts;
    private LocalDate timeStart;
    private LocalDate timeEnd;
    private List<Long> memberIds;
}
