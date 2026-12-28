package com.finscope.sec;

/** Builds links to original filings on sec.gov. */
public final class SecLinks {
    private SecLinks() {}

    public static String filingIndex(long cik, String accession) {
        return folder(cik, accession) + accession + "-index.htm";
    }

    public static String document(long cik, String accession, String document) {
        return document == null || document.isBlank() ? filingIndex(cik, accession) : folder(cik, accession) + document;
    }

    private static String folder(long cik, String accession) {
        return "https://www.sec.gov/Archives/edgar/data/" + cik + "/" + accession.replace("-", "") + "/";
    }
}
