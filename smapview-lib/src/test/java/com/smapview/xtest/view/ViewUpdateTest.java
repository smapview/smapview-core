package com.smapview.xtest.view;

import org.junit.jupiter.api.Test;

import com.smapview.view.GraphBuilder;
import com.smapview.view.GraphBuilderException;
import com.smapview.view.JoinScope;
import com.smapview.view.TestView;
import com.smapview.view.TestViewBuilder;
import com.smapview.view.View;
import com.smapview.view.ViewRequestException;
import com.smapview.view.ViewUpdate;

public class ViewUpdateTest {

	static int ipRoot = 0;
	
	@Test
	void simpleNodes() throws Exception {
		View view = TestViewBuilder.newWithSchema("servers")
				.setRootType("ConfigSource")
				.addPathField("ConfigSource.items", "ConfigItem.source")
				.addPointerField("ConfigSource.name")
				// here we use the name field defined on the interface
				.addPointerField("ConfigItem.name")
				.build();
		ViewUpdate update = view.startUpdate();
		try (GraphBuilder builder = update.startGraphUpdate()) {
			addCmdb(builder);
			addCmdbTemplates(builder);
			addCmdbServers(builder);
			complete(builder);
			update.complete();
		}
	}

	@Test
	void nodesAndSubNodes() throws Exception {
		View view = TestViewBuilder.newWithSchema("servers")
				.setRootType("ConfigSource")
				.addPathField("ConfigSource.items", "ConfigItem.source")
				.addPathField("Server.networkCards", "NetworkCard.server")
				.addPointerField("ConfigSource.name")
				.addPointerField("ConfigItem.name")
				.addPointerField("NetworkCard.name")
				.build();
		ViewUpdate update = view.startUpdate();
		try (GraphBuilder builder = update.startGraphUpdate()) {
			addCmdb(builder);
			addServersWithCards(builder);
			complete(builder);
			update.complete();
		}
	}

	@Test
	void nodesWithGraphLinks() throws Exception {
		TestView view = (TestView)
				TestViewBuilder.newWithSchema("servers")
				.setRootType("ConfigSource")
				.addPathField("ConfigSource.items", "ConfigItem.source")
				.addPointerField("ConfigSource.name")
				.addPointerField("ConfigItem.name")
				.addLinkField("Server.template", "Template.servers")
				.withSingleJoin("name", JoinScope.GRAPH)
				.build();
		ViewUpdate update = view.startUpdate();
		try (GraphBuilder builder = update.startGraphUpdate()) {
			addCmdb(builder);
			addCmdbTemplates(builder);
			addServersWithTemplates(builder);
			complete(builder);
			update.complete();
		}
		view.execGraphQL("{ queryServer { name, template { name } } }")
		.checkValues("template.name", "Ubuntu 16", "Ubuntu 18");
	}

	@Test
	void nodesWithSpaceLinks() throws Exception {
		TestView view = (TestView)
				TestViewBuilder.newWithSchema("servers")
				.setRootType("ConfigSource")
				.addPathField("ConfigSource.items", "ConfigItem.source")
				.addPointerField("ConfigSource.name")
				.addPointerField("ConfigItem.name")
				.addLinkField("Package.software", "Software.packages")
				.withSingleJoin("name", JoinScope.SPACES)
				.build();
		ViewUpdate update = view.startUpdate();
		try (GraphBuilder builder = update.startGraphUpdate()) {
			builder.setLinkSpaces("ANSIBLE", "MAIN");
			addPackages(builder, "Ansible");
		}
		try (GraphBuilder builder = update.startGraphUpdate()) {
			builder.setLinkSpaces("PUPPET", "MAIN");
			addPackages(builder, "Puppet");
		}
		try (GraphBuilder builder = update.startGraphUpdate()) {
			builder.setLinkSpaces("MAIN");
			addCmdb(builder);
			addCmdbSoftwares(builder);
			complete(builder);
		}
		update.complete();
		view.execGraphQL("{ queryPackage { name, software { name } } }")
		.checkValues("software.name", "Firefox", "LibreOffice");
	}

	void addCmdb(GraphBuilder builder) throws GraphBuilderException, ViewRequestException {
		builder.node("ConfigSource").set("name", "CMDB");
	}
	
	void complete(GraphBuilder builder) throws GraphBuilderException, ViewRequestException {
		// end root node
		builder.endNode();
	}
	
	void addCmdbServers(GraphBuilder builder) throws GraphBuilderException, ViewRequestException {
		builder.node("Server")
			.set("name", "HERMES")
			.endNode();
		builder.node("Server")
			.set("name", "APOLLO")
			.endNode();
	}

	void addCmdbTemplates(GraphBuilder builder) throws GraphBuilderException, ViewRequestException {
		builder.node("Template")
			.set("name", "Ubuntu 16")
			.endNode();
		builder.node("Template")
			.set("name", "Ubuntu 18")
			.endNode();
		builder.node("Template")
			.set("name", "Ubuntu 20")
			.endNode();
	}
	
	void addServersWithCards(GraphBuilder builder) throws GraphBuilderException, ViewRequestException {
		builder.node("Server")
			.set("name", "HERMES")
			.node("NetworkCard")
				.set("name", "ETH0")
				.set("ipAddress", "192.168.0.51")
				.set("zone", "INT")
				.endNode()
			.endNode();
		builder.node("Server")
			.set("name", "APOLLO")
			.node("NetworkCard")
				.set("name", "ETH0")
				.set("ipAddress", "192.168.0.52")
				.set("zone", "INT")
				.endNode()
			.endNode();
	}

	void addServersWithTemplates(GraphBuilder builder) throws GraphBuilderException, ViewRequestException {
		builder.node("Server")
			.set("name", "HERMES")
			.set("template", "Ubuntu 16")
			.endNode();
		builder.node("Server")
			.set("name", "APOLLO")
			.set("template", "Ubuntu 18")
			.endNode();
	}
	
	void addCmdbSoftwares(GraphBuilder builder) throws GraphBuilderException, ViewRequestException {
		builder.node("Software")
			.set("name", "Firefox")
			.endNode();
		builder.node("Software")
			.set("name", "LibreOffice")
			.endNode();
	}	

	void addPackages(GraphBuilder builder, String source) throws GraphBuilderException, ViewRequestException {
		builder.node("ConfigSource")
			.set("name", source)
			.node("Package")
				.set("name", "Firefox 154.0.1")
				.set("software", "Firefox")
				.endNode()
			.node("Package")
				.set("name", "LibreOffice 26.2.6")
				.set("software", "LibreOffice")
				.endNode()
			.endNode();
	}	

}
