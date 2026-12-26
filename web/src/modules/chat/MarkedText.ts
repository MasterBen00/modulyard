import type { FunctionalComponent } from 'vue'
import { marks } from '../../core/ui/marks'

const MarkedText: FunctionalComponent<{ text: string; names?: string[] }> = (props) => marks(props.text, props.names)
MarkedText.props = ['text', 'names']
export default MarkedText
