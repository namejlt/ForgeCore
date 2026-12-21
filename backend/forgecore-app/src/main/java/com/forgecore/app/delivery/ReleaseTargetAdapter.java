package com.forgecore.app.delivery;
public interface ReleaseTargetAdapter { ReleaseReceipt request(ReleaseRequest request); ReleaseReceipt rollback(ReleaseRequest request); }
