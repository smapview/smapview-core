package com.smapview.view;

import java.util.HashMap;
import java.util.Map;

import com.smapview.view.GraphBuilder.BuildContext;
import com.smapview.view.ViewNode.NodeFlag;

import jakarta.json.JsonObject;
import jakarta.json.stream.JsonParser;

class MutationBatch {
	
	private class Mutation {
		
		BuildContext context;
		
		final GraphFieldSet fieldSet;
		
		public Mutation(BuildContext context) {
			this.context = context;
			this.fieldSet = context.nodeType.fieldSet;
		}
		
		void parseResult(JsonParser parser) throws ViewRequestException {
			while (parser.hasNext()) {
				JsonParser.Event event = parser.next();
				switch(event) {
				case START_OBJECT:
					handleResult(parser.getObject());
					break;
				case END_OBJECT:
					return;
				default:
					break;
				}
			}
		}
		
		void handleResult(JsonObject result) throws ViewRequestException {
			ViewNode node =  builder.update.readNodeInfo(
					context.parent.viewNode, 
					context.getBasePath(), fieldSet, result);
			if (node != context.viewNode) {
				Common.trace("Unexpected node for mutated %s", context.nodePath);
				throw new IllegalStateException();
			}
			node.remove(NodeFlag.IN_BATCH);
			if (node.has(NodeFlag.NEW)) node.add(NodeFlag.CREATED);
			else node.add(NodeFlag.UPDATED);
		}
		
	}
	
	final GraphBuilder builder;

	final Map<String,Mutation> nodeMap;

	final ViewRequest request;
	
	MutationBatch(GraphBuilder builder, int maxSize) {
		if (maxSize > ViewRequest.MAX_ITEM_COUNT) {
			throw new IllegalArgumentException();
		}
		this.builder = builder;
		this.nodeMap = new HashMap<>(maxSize * 2);
		this.request = builder.update.context.view.newGraphqlMutation();
	}
	
	void add(BuildContext context) {
		context.viewNode.add(NodeFlag.IN_BATCH);
		ViewNode node = context.viewNode;
		String alias = node.getNodeId() == null? request.writeAdd(context)
				: request.writeUpdate(context);
		nodeMap.put(alias, new Mutation(context));
	}
	
	void execute() throws ViewRequestException {
		try (JsonParser parser = request.execToParser()) {
			Mutation mutation = null;
			while (parser.hasNext()) {
				JsonParser.Event event = parser.next();
				switch(event) {
				case KEY_NAME:
					String keyName = parser.getString();
					mutation = nodeMap.get(keyName);
					if (mutation == null) {
						throw new ViewRequestException("Invalid alias: " + keyName);
					}
					else Common.trace("Got result for mutation alias %s", keyName);
					break;
				case START_OBJECT:
					if (mutation == null) throw new IllegalStateException();
					else mutation.parseResult(parser);
					break;
				case END_OBJECT:
					return;
				default:
					break;
				}
			}
		}
		catch (IllegalStateException e) {
			throw new ViewRequestException("Cannot read response");
		}
	}
	
	int size() {
		return nodeMap.size();
	}
		
}
