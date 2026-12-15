package uk.gov.hmcts.ccd.documentam.befta;

import org.junit.platform.suite.api.Suite;
import org.junit.platform.suite.api.IncludeEngines;
import org.junit.platform.suite.api.SelectClasspathResource;
import org.junit.platform.suite.api.BeforeSuite;
import org.junit.platform.suite.api.AfterSuite;
import org.junit.platform.suite.api.ConfigurationParameter;
import uk.gov.hmcts.befta.BeftaMain;

import static io.cucumber.junit.platform.engine.Constants.GLUE_PROPERTY_NAME;
import static io.cucumber.junit.platform.engine.Constants.PLUGIN_PROPERTY_NAME;
import static io.cucumber.junit.platform.engine.Constants.FILTER_TAGS_PROPERTY_NAME;

@Suite
@IncludeEngines("cucumber")
@SelectClasspathResource("features")
@ConfigurationParameter(key = GLUE_PROPERTY_NAME, value = "uk.gov.hmcts.befta.player")
@ConfigurationParameter(key = PLUGIN_PROPERTY_NAME, value = "json:target/cucumber.json")
@ConfigurationParameter(key = FILTER_TAGS_PROPERTY_NAME, value = "not @Ignore")
public class CaseDocumentApiBeftaRunner {

    private CaseDocumentApiBeftaRunner() {
    }

    @BeforeSuite
    public static void setUp() {
        BeftaMain.setUp(new CaseDocumentAmTestAutomationAdapter());
    }

    @AfterSuite
    public static void tearDown() {
        BeftaMain.tearDown();
    }

}
