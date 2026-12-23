package com.rsdp.dto.request;

import com.rsdp.dto.ProductBoundingBox;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.*;

/** 来源与录入组分开，允许同页多款及跨页归集。 */
public final class PdfEntry {
    private PdfEntry() {}
    public record Asset(UUID id,String hash,int width,int height,List<Float> matrix) {}
    public record Hint(String model,String name,String size,String unit,String color,String material,
                       String raw,Integer image) {}
    public record Page(int number,int rotation,int correction,float scale,float[] bounds,String text,
                       Asset preview,Asset thumbnail,List<Asset> images,List<Hint> hints,List<List<Integer>> sampled,String failure) {}
    public record Book(String name,String hash,int count,int operator,List<Page> pages,JsonNode workspace) {}
    public record Candidate(int key,String model,boolean verified,List<Integer> pages,SingleEntry form,String excluded) {}
    public record Save(long revision,List<Candidate> items,JsonNode workspace) {}
    public record Draft(UUID id,Candidate item,String state,String note,String target,int attempts,boolean joined) {}
    public record Task(String task,long revision,Book book,List<Draft> drafts,SingleEntry.Confirm running) {}
    public record Selection(long revision,List<UUID> ids) {}
    public record Line(UUID id,List<String> sizes,List<String> warnings,Map<String,java.math.BigDecimal> salePrices) {}
    public record Plan(UUID token,List<Line> lines) {}
    public record Crop(int page,UUID source,ProductBoundingBox box,int version) {}
    public record Subject(ProductBoundingBox box,String category,String label,String occlusion,String reason,Double confidence) {}
    public record Detection(String model,int width,int height,List<Subject> subjects) {}
}
