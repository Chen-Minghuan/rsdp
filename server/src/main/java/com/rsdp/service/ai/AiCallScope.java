package com.rsdp.service.ai;

/** 仅在执行调用的线程传递业务标识。异步任务从持久化输入重新建立上下文。 */
public final class AiCallScope implements AutoCloseable {
    record Origin(String task,String product,String batch,String source,String category) {}
    private static final ThreadLocal<AiCallScope> LOCAL = new ThreadLocal<>();
    private final AiCallScope previous;
    final Origin origin;
    final String operation;
    final String model;
    final boolean embedding;

    private AiCallScope(Origin origin,String operation,String model,boolean embedding) {
        this.previous=LOCAL.get();
        this.origin=origin;
        this.operation=operation;
        this.model=model;
        this.embedding=embedding;
        LOCAL.set(this);
    }

    /** 绑定本次业务调用来源，关闭后恢复调用前的上下文。 */
    public static AiCallScope source(String task,String product,String batch,String source,String category) {
        return new AiCallScope(new Origin(task,product,batch,source,category),null,null,false);
    }

    static AiCallScope call(String operation,String model,boolean embedding) {
        var parent=LOCAL.get();
        var origin=parent==null ? new Origin(null,null,null,"direct",null) : parent.origin;
        return new AiCallScope(origin,operation,model,embedding);
    }

    static AiCallScope current() { return LOCAL.get(); }

    /** 恢复外层调用，避免线程复用串入上一款商品。 */
    @Override public void close() {
        if (previous==null) LOCAL.remove();
        else LOCAL.set(previous);
    }
}
