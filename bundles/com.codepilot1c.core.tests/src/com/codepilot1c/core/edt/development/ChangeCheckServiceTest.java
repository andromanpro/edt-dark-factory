package com.codepilot1c.core.edt.development;
import static org.junit.Assert.*;
import org.junit.Test;
import java.util.*;
import java.nio.file.*;
public class ChangeCheckServiceTest {
    static class Backend implements ChangeCheckService.Backend {
        List<Map<String,Object>> diagnostics=new ArrayList<>();boolean busy=false;
        public Map<String,Object> capture(String p,List<String> f){return new LinkedHashMap<>(Map.of("project",p,"project_location","fixture","diagnostics",new ArrayList<>(diagnostics),"files",List.of(Map.of("path","src/CommonModules/Fixture/Module.bsl","object","CommonModules/Fixture","sha256","hash")),"builders_busy",busy,"git_state","explicit_files","branch",""));}
        public Map<String,Object> run(String id){return Map.of("run_id",id,"project",id.equals("wrong")?"Other":"Fixture","phase","completed","terminal",true,"event_cursor",0);}
    }
    @Test public void oversizedDeltaIsIndexedOnceAndLastRecordIsAccessible() throws Exception {
        try (var fixture = new TestDataLedgerTest.Fixture()) {
            var backend = new Backend();
            var service = new ChangeCheckService(fixture.path, backend);
            String baseline = (String) service.baseline("Fixture", null).get("baseline_id");
            for (int i = 0; i < 10_001; i++) {
                backend.diagnostics.add(Map.of("path", "src/CommonModules/Demo/Module.bsl", "line", i + 1,
                        "severity", 2, "message", "Я".repeat(350)));
                if (i == 5999) {
                    var partial = service.changes("Fixture", null, baseline, null);
                    assertEquals(6000L, partial.get("new_errors"));
                    var saved = fixture.path.resolve(partial.get("check_id") + ".snapshot");
                    assertTrue(Files.size(saved) < 6L * 1024 * 1024);
                }
            }
            var result = service.changes("Fixture", null, baseline, null);
            assertEquals(10001L, result.get("new_errors"));
            String id = (String) result.get("check_id");
            for (String section : List.of("diagnostics", "diagnostics_added")) {
                var page = service.details("Fixture", id, section, 99, 2);
                assertEquals(10001, page.get("total"));
                assertEquals(2, ((List<?>)page.get("items")).size());
                var last = service.details("Fixture", id, section, 10000, 50);
                var row = (Map<?,?>)((List<?>)last.get("items")).get(0);
                assertEquals(10001, ((Number)row.get("line")).intValue());
                assertEquals(false, last.get("has_more"));
            }
            Path saved = fixture.path.resolve(id + ".snapshot");
            try (var broken = new java.io.RandomAccessFile(saved.toFile(), "rw")) {
                broken.seek(broken.length() - 8);
                broken.writeLong(Long.MAX_VALUE);
            }
            assertThrows(IllegalArgumentException.class, () -> service.details("Fixture", id, "files", 0, 1));
        }
    }

    @Test public void duplicateMarkersAndDifferentRulesDoNotCancelOneAnother() throws Exception {
        try (var fixture = new TestDataLedgerTest.Fixture()) {
            var backend = new Backend();
            var service = new ChangeCheckService(fixture.path, backend);
            var row = Map.<String,Object>of("path","a.bsl","line",1,"severity",2,"message","same","code","A");
            backend.diagnostics.add(row);
            String baseline = (String) service.baseline("Fixture", null).get("baseline_id");
            backend.diagnostics.add(row);
            var result = service.changes("Fixture", null, baseline, null);
            assertEquals(1L, result.get("new_errors"));
            String id = (String) result.get("check_id");
            backend.diagnostics.clear();
            backend.diagnostics.add(Map.of("path","a.bsl","line",1,"severity",2,"message","same","code","B"));
            var next = service.changes("Fixture", null, id, null);
            assertEquals(1L, next.get("new_errors"));
            assertEquals(2, service.details("Fixture", (String)next.get("check_id"),
                    "diagnostics_removed", 0, 10).get("total"));
        }
    }

    @Test public void legacyBaselineAndChangedScopeCannotProveNoNewErrors() throws Exception {
        try (var fixture = new TestDataLedgerTest.Fixture()) {
            var backend = new Backend();
            var service = new ChangeCheckService(fixture.path, backend);
            String legacy = "check-" + UUID.randomUUID();
            Files.writeString(fixture.path.resolve(legacy+".json"),
                    new com.google.gson.Gson().toJson(backend.capture("Fixture", null)));
            assertEquals(1, service.details("Fixture", legacy, "files", 0, 1).get("total"));
            assertEquals("unknown_legacy_baseline", service.changes("Fixture", null, legacy, null).get("new_errors"));
            String id = (String)service.baseline("Fixture", List.of("a.bsl")).get("baseline_id");
            var changed = service.changes("Fixture", List.of("b.bsl"), id, null);
            assertEquals("unknown_scope_changed", changed.get("new_errors"));
            assertEquals("explicit_files", changed.get("diagnostic_scope"));
            assertEquals(false, changed.get("project_diagnostics_complete"));
        }
    }

    @Test public void baselineDeltaSurvivesJsonNumericConversion()throws Exception{try(var f=new TestDataLedgerTest.Fixture()){Backend b=new Backend();b.diagnostics.add(Map.of("path","a.bsl","line",1,"severity",2,"message","old"));var service=new ChangeCheckService(f.path,b);String id=(String)service.baseline("Fixture",null).get("baseline_id");assertEquals(0L,service.changes("Fixture",null,id,null).get("new_errors"));b.diagnostics.add(Map.of("path","a.bsl","line",2,"severity",2,"message","new"));var result=service.changes("Fixture",null,id,null);assertEquals(1L,result.get("new_errors"));assertEquals(2L,result.get("errors"));}}
    @Test public void absentBaselineDoesNotInventNewErrorsOrRuntimeSuccess()throws Exception{try(var f=new TestDataLedgerTest.Fixture()){var service=new ChangeCheckService(f.path,new Backend());var result=service.changes("Fixture",null,null,null);assertEquals("unknown_without_baseline",result.get("new_errors"));assertEquals(false,result.get("runtime_verified"));assertEquals(false,result.get("writes_database"));}}
    @Test public void busyBuilderAndWrongRunAreExplicit()throws Exception{try(var f=new TestDataLedgerTest.Fixture()){Backend b=new Backend();b.busy=true;var service=new ChangeCheckService(f.path,b);assertEquals("builders_running",service.changes("Fixture",null,null,null).get("static_verdict"));assertThrows(IllegalArgumentException.class,()->service.changes("Fixture",null,null,"wrong"));}}
    @Test public void detailsArePagedAndProjectBound()throws Exception{try(var f=new TestDataLedgerTest.Fixture()){Backend b=new Backend();for(int i=0;i<7;i++)b.diagnostics.add(Map.of("path","f","line",i,"severity",2,"message","e"));var service=new ChangeCheckService(f.path,b);var result=service.changes("Fixture",null,null,null);String id=(String)result.get("check_id");assertEquals(true,service.details("Fixture",id,"diagnostics",0,2).get("has_more"));assertEquals(2,((List<?>)service.details("Fixture",id,"diagnostics",0,2).get("items")).size());assertThrows(IllegalArgumentException.class,()->service.details("Other",id,"diagnostics",0,2));assertThrows(IllegalArgumentException.class,()->service.details("Fixture",id,"arbitrary",0,2));}}
    @Test public void identicalPollsReuseSnapshotAndBoundLargeFileReads()throws Exception{try(var f=new TestDataLedgerTest.Fixture()){Backend backend=new Backend();var service=new ChangeCheckService(f.path,backend);String a=(String)service.changes("Fixture",null,null,null).get("check_id"),c=(String)service.changes("Fixture",null,null,null).get("check_id");assertEquals(a,c);Path root=f.path.toRealPath();Files.writeString(root.resolve("small.txt"),"small");try(var sparse=new java.io.RandomAccessFile(root.resolve("large.bin").toFile(),"rw")){sparse.setLength(9L*1024*1024);}var rows=ChangeCheckService.inspectFiles(root,List.of("small.txt","large.bin"));assertEquals("hashed",rows.get(0).get("hash_state"));assertEquals("omitted_size_limit",rows.get(1).get("hash_state"));assertEquals("omitted",rows.get(1).get("sha256"));assertThrows(IllegalArgumentException.class,()->ChangeCheckService.inspectFiles(root,List.of("../escape")));}}
    @Test public void omittedHashNeverLooksLikeZeroChanges()throws Exception{try(var f=new TestDataLedgerTest.Fixture()){Backend backend=new Backend(){@Override public Map<String,Object> capture(String p,List<String> files){var map=super.capture(p,files);map.put("files",List.of(Map.of("path","large.bin","sha256","omitted","hash_state","omitted_size_limit")));return map;}};var service=new ChangeCheckService(f.path,backend);String id=(String)service.baseline("Fixture",null).get("baseline_id");var result=service.changes("Fixture",null,id,null);assertEquals("unknown_incomplete_comparison",result.get("changed_files"));assertEquals(1L,result.get("unknown_file_changes"));assertEquals(false,result.get("file_comparison_complete"));}}
    @Test public void explicitFileOutsideBaselineIsUnknownNotNew()throws Exception{try(var f=new TestDataLedgerTest.Fixture()){Backend backend=new Backend(){@Override public Map<String,Object> capture(String p,List<String> files){var map=super.capture(p,files);map.put("files",List.of(Map.of("path",files.get(0),"sha256","same")));return map;}};var service=new ChangeCheckService(f.path,backend);String id=(String)service.baseline("Fixture",List.of("A")).get("baseline_id");var result=service.changes("Fixture",List.of("B"),id,null);assertEquals("unknown_incomplete_comparison",result.get("changed_files"));assertEquals(0L,result.get("known_changed_files"));assertEquals(1L,result.get("unknown_file_changes"));}}
    @Test public void scenarioSourceMatchIsExplicitAndChangesInvalidateIt()throws Exception{try(var f=new TestDataLedgerTest.Fixture()){
        class ReceiptBackend extends Backend {
            String hash="old";final Map<String,Object> receipt=Map.of("complete",true,"sha256","old","project_location","fixture");
            public Map<String,Object> run(String id){var r=new HashMap<>(super.run(id));r.put("source_receipts",Map.of("before",receipt,"launch",receipt,"finished",receipt));return r;}
            public Map<String,Object> sourceReceipt(String p){return Map.of("complete",true,"sha256",hash,"project_location","fixture");}
        }
        var backend=new ReceiptBackend();var service=new ChangeCheckService(f.path,backend);assertEquals("matched_at_checkpoints",service.changes("Fixture",null,null,"own").get("scenario_sources_match"));backend.hash="edited";assertEquals("changed",service.changes("Fixture",null,null,"own").get("scenario_sources_match"));
    }}
}
