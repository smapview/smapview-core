package com.smapview.view;

import java.util.LinkedList;
import java.util.List;

public class LinkStrategy {

	final NodeField linkField;
	
	final short linkId;
	
	final List<JoinStrategy> joinStrategies = new LinkedList<>();
	
	JoinStrategy singleJoin;
	
	LinkStrategy(NodeField linkField, NodeField reverseField, ViewBuilder builder) {
		this.linkField = linkField;
		Common.trace("Creating new link strategy for %s, reverse %s", linkField, reverseField);
		linkField.markAsLink(this, reverseField, builder);
		this.linkId = builder.register(this);
	}
				
}
