package com.smapview.view;

import java.util.List;

import com.smapview.view.ViewUpdate.LinkSpace;

/**
 * A node with known location in view tree.
 */
class ViewNode {

	enum NodeFlag {
		
		NEW(0x01),
		
		BUILDING(0x02),
		
		IN_BATCH(0x04),
		
		CREATED(0x08),
		
		UPDATED(0xf0);
		
		final int value;
		
		NodeFlag(int value) {
			this.value = value;
		}
		
	}
	
	final ViewNode parentNode;

	long timestamp;

	private byte flags = 0;
			
	private LinkEndpoint endpoint;
	
	ViewNode(ViewNode parentNode) {
		this.parentNode = parentNode;
		this.endpoint = new LinkEndpoint(getLinkScope());
	}
	
	void add(NodeFlag... flags) {
		for (NodeFlag flag : flags)	this.flags |= flag.value; 
	}

	void remove(NodeFlag flag) {
		this.flags &= ~flag.value; 
	}

	boolean has(NodeFlag flag) {
		return (this.flags & flag.value) != 0; 
	}

	boolean hasAny(NodeFlag... flags) {
		for (NodeFlag flag : flags) if (has(flag)) return true;
		return false;
	}
	
	List<LinkSpace> getLinkScope() {
		if (parentNode != null) return parentNode.getLinkScope();
		else throw new UnsupportedOperationException();
	}
	
	String getNodeId() {
		return endpoint.nodeId;
	}
	
	void setNodeId(String nodeId) {
		endpoint.nodeId = nodeId;
	}
	
	LinkEndpoint asEndpoint() {
		return endpoint;
	}
	
}
