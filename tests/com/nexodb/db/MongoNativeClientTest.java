package com.nexodb.db;

/** Verifies MongoDB URI safety and bounded native catalog reads without a live server. */
public final class MongoNativeClientTest {
    public static void main(String[] args) {
        String uri = MongoNativeClient.buildUri("::1", 27018, "user:name", "p@ ss".toCharArray(), "admin db", true);
        if (!uri.equals("mongodb://user%3Aname:p%40%20ss@[::1]:27018/?authSource=admin%20db&tls=true"
                + "&serverSelectionTimeoutMS=8000&connectTimeoutMS=7000&socketTimeoutMS=12000"))
            throw new AssertionError("URI MongoDB no normalizada: " + uri);
        if (MongoNativeClient.clampLimit(0, 100) != 1 || MongoNativeClient.clampLimit(1000, 100) != 100)
            throw new AssertionError("El límite de lecturas MongoDB no está acotado");
        boolean rejected = false;
        try { MongoNativeClient.clampLimit(1, 0); } catch (IllegalArgumentException expected) { rejected = true; }
        if (!rejected) throw new AssertionError("Aceptó un límite máximo inválido");
        System.out.println("MongoNativeClientTest: OK (URI, credenciales codificadas y límites acotados)");
    }
}
