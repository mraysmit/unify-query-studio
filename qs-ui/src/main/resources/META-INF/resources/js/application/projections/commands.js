export function commands({project,canSave}) {
  return Object.freeze({
    saveQuery:canSave && 'query.save', backstageSave:canSave && 'query.saveFromFile',
    newQuery:'query.choose', new:'query.design', save:canSave && 'query.save',
    shortcut:canSave && (project ? 'project.save' : 'query.save'), escape:'file.close'
  });
}
